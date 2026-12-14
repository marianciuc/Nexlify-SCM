package com.marianciuc.nexifly.billing.ksef;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocument;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocumentRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome;
import com.marianciuc.nexifly.billing.ksef.KsefStateMachine.SubmissionState;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import jakarta.persistence.EntityManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which invoices go to KSeF and what a user can do about them (plan decisions 11 and 13): enqueue at issue, send a
 * rejected invoice again, forget the submission of a cancelled one, serve the UPO. The sending itself is
 * {@link KsefSubmissionProcessor}'s.
 */
@Slf4j
@Service
public class KsefSubmissions {

    /** Gave up without an answer from KSeF ({@link KsefRetryPolicy#GIVE_UP_AFTER} after the first attempt). */
    public static final String UNREACHABLE = "KSEF_UNREACHABLE";
    /** KSeF answered 440 (duplicate) without naming the original, until the retry policy gave up. */
    public static final String DUPLICATE_UNRESOLVED = "KSEF_DUPLICATE_UNRESOLVED";
    /** The stored FA(3) document no longer matches {@code invoices.xml_sha256} (or is missing): never rebuilt. */
    public static final String XML_MISMATCH = "KSEF_XML_MISMATCH";
    /** {@code ksef_submissions.last_error_text} and {@code invoices.ksef_error_text}. */
    static final int ERROR_TEXT_MAX = 1024;
    /** {@code ksef_submissions.last_error_code} and {@code invoices.ksef_error_code}. */
    static final int ERROR_CODE_MAX = 64;
    private static final Pattern JWT = Pattern.compile("eyJ[A-Za-z0-9_-]*\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\p{Cf}]+");

    private final KsefSubmissionRepository submissions;
    private final KsefSettingsRepository settings;
    private final InvoiceRepository invoices;
    private final InvoiceDocumentRepository documents;
    private final ObjectProvider<KsefGateway> gateways;
    private final ObjectProvider<KsefRetryGuard> guards;
    private final KsefEvents events;
    private final EntityManager em;
    private final Clock clock;

    public KsefSubmissions(KsefSubmissionRepository submissions, KsefSettingsRepository settings,
                           InvoiceRepository invoices, InvoiceDocumentRepository documents,
                           ObjectProvider<KsefGateway> gateways, ObjectProvider<KsefRetryGuard> guards,
                           KsefEvents events, EntityManager em, Clock clock) {
        this.submissions = submissions;
        this.settings = settings;
        this.invoices = invoices;
        this.documents = documents;
        this.gateways = gateways;
        this.guards = guards;
        this.events = events;
        this.em = em;
        this.clock = clock;
    }

    /**
     * Decision 11, once, at issue (after the FA(3) document is stored): KSeF on for this deployment and the company,
     * not a pro forma, and a buyer NIP or {@code send_without_nip} → {@code ksef_status = PENDING} and a
     * {@code QUEUED} submission due now; otherwise the invoice stays {@code NOT_APPLICABLE} for good.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public KsefStatus enqueueIfApplicable(Invoice inv) {
        if (!applicable(inv)) {
            return inv.getKsefStatus();
        }
        submissions.save(new KsefSubmission(inv.getId(), inv.getIssuerCompanyId(), clock.instant()));
        inv.setKsefStatus(KsefStatus.PENDING);
        log.info("Invoice {} queued for KSeF", inv.getNumber());
        return KsefStatus.PENDING;
    }

    private boolean applicable(Invoice inv) {
        if (inv.getKind() == InvoiceKind.PROFORMA || !inv.getKind().isDirect()
                || inv.getKsefStatus() != KsefStatus.NOT_APPLICABLE || gateways.getIfAvailable() == null) {
            return false;
        }
        KsefSettings s = settings.findById(inv.getIssuerCompanyId()).orElse(null);
        if (s == null || !s.isEnabled()) {
            return false;
        }
        return (inv.getBuyerNip() != null && !inv.getBuyerNip().isBlank()) || s.isSendWithoutNip();
    }

    /**
     * The one rule of a manual retry, used by {@link #retry} and by the {@code actions.canRetryKsef} of the views:
     * the invoice is {@code REJECTED} (whatever the code, also {@code KSEF_DUPLICATE_UNRESOLVED}) and not cancelled.
     */
    public static boolean retryable(Invoice inv) {
        return inv.getStatus() != InvoiceStatus.CANCELLED && inv.getKsefStatus() == KsefStatus.REJECTED;
    }

    /**
     * Sends a rejected invoice again: the stored FA(3) document and the number stay; attempts, the first attempt and
     * the error are reset, the submission is {@code QUEUED} and due now, the invoice {@code PENDING} (one
     * {@code InvoiceKsefStatusChanged}). Only a {@code REJECTED} invoice that is not cancelled, else 409
     * {@code KSEF_RETRY_NOT_ALLOWED}; {@code mode=off} → 409 {@code KSEF_DISABLED}. The caller holds the invoice's
     * order lock; {@link KsefRetryGuard} may refuse (an advance that would exceed its order).
     */
    @Transactional
    public Invoice retry(UUID invoiceId) {
        if (gateways.getIfAvailable() == null) {
            throw KsefErrors.disabled();
        }
        Invoice inv = invoices.findById(invoiceId).orElseThrow(() -> new NotFoundException("Invoice " + invoiceId));
        em.refresh(inv);
        if (!retryable(inv)) {
            throw KsefErrors.retryNotAllowed(inv.getNumber(),
                    inv.getStatus() == InvoiceStatus.CANCELLED ? "cancelled" : inv.getKsefStatus().name());
        }
        KsefRetryGuard guard = guards.getIfAvailable();
        if (guard != null) {
            guard.beforeRetry(inv);
        }
        Instant now = clock.instant();
        KsefSubmission sub = submissions.findByInvoiceId(invoiceId)
                .orElseGet(() -> {
                    KsefSubmission s = new KsefSubmission(invoiceId, inv.getIssuerCompanyId(), now);
                    s.setState(SubmissionState.FAILED);
                    return s;
                });
        sub.setState(KsefStateMachine.apply(sub.getState(), Outcome.MANUAL_RETRY));
        sub.setAttempts(0);
        sub.setStatusRetries(0);
        sub.setFirstAttemptAt(null);
        sub.setNextAttemptAt(now);
        sub.setSessionRef(null);
        sub.setInvoiceRef(null);
        sub.setLastErrorCode(null);
        sub.setLastErrorText(null);
        sub.setUpdatedAt(now);
        submissions.save(sub);
        KsefStatus before = inv.getKsefStatus();
        inv.setKsefStatus(sub.getState().ksefStatus());
        inv.setKsefErrorCode(null);
        inv.setKsefErrorText(null);
        invoices.save(inv);
        events.statusChanged(inv, before);
        log.info("Invoice {} queued for KSeF again by hand", inv.getNumber());
        return inv;
    }

    /** A cancelled invoice (only possible while REJECTED or NOT_APPLICABLE) is never sent: its submission goes. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelled(Invoice inv) {
        submissions.findByInvoiceId(inv.getId()).ifPresent(s -> {
            if (s.getState() != SubmissionState.FAILED) {
                throw new IllegalStateException("A cancelled invoice " + inv.getNumber() + " is still " + s.getState()
                        + " in KSeF");
            }
            submissions.delete(s);
        });
    }

    /** The UPO stored for the invoice; 404 {@code INVOICE_UPO_NOT_AVAILABLE} when there is none. */
    @Transactional(readOnly = true)
    public byte[] upo(UUID invoiceId) {
        return documents.findById(new InvoiceDocument.Key(invoiceId, InvoiceDocument.UPO))
                .map(InvoiceDocument::getContent)
                .orElseThrow(KsefErrors::upoNotAvailable);
    }

    @Transactional(readOnly = true)
    public boolean hasUpo(UUID invoiceId) {
        return documents.existsById(new InvoiceDocument.Key(invoiceId, InvoiceDocument.UPO));
    }

    @Transactional(readOnly = true)
    public Optional<KsefSubmission> find(UUID invoiceId) {
        return submissions.findByInvoiceId(invoiceId);
    }

    /** KSeF's text as it may be stored: no control characters, nothing token-like, at most {@code max} characters. */
    static String text(String raw, int max) {
        if (raw == null) {
            return null;
        }
        String t = CONTROL.matcher(JWT.matcher(raw).replaceAll("[…]")).replaceAll(" ").trim();
        return t.length() <= max ? t : t.substring(0, max - 1) + "…";
    }
}
