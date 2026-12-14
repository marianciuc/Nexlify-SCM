package com.marianciuc.nexifly.billing.ksef;

import java.math.BigDecimal;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocument;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocumentRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.AccessToken;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.InvoiceStatus;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.OnlineSession;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService.KsefCredentials;
import com.marianciuc.nexifly.billing.ksef.KsefStateMachine.Outcome;
import com.marianciuc.nexifly.billing.ksef.KsefStateMachine.SubmissionState;
import com.marianciuc.nexifly.commons.error.DomainException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One run of the KSeF submission job: first the due {@code SENT} and {@code UPO_PENDING} submissions are polled,
 * then the due {@code QUEUED} ones are sent, per company in one online session (plan decision 14: at most
 * {@code billing.ksef.batch-size}, in the invoices' issue order, the session closed right after sending).
 *
 * <p>Every submission is read in a short transaction, the KSeF call runs with no transaction (no DB connection or
 * row lock is held while KSeF answers), and the outcome is recorded in a new transaction that checks the
 * submission's {@code version} first (a submission changed meanwhile is left alone). The stored FA(3) bytes are sent
 * exactly as stored, after checking them against {@code invoices.xml_sha256}. Exactly one
 * {@code InvoiceKsefStatusChanged} is written per actual change of the invoice's {@code ksef_status}.
 *
 * <p>Credentials: per company and run the token is taken together with the fingerprint of the certificate it was
 * signed in with; a token of unknown origin (e.g. a sign-in that overlapped a credentials change) is dropped and
 * signed in again, and when the stored certificate changes during the batch the company's batch stops (the next run
 * continues). A closed or expired session — a 404 on send as the API documents it, or the 500 live KSeF TEST answers
 * instead ({@code KSEF_SEND_SERVER_ERROR}) — gets a new session and one more send of that document within the same
 * attempt; a second failure backs off like any other. A run stops taking new work after {@link #RUN_BUDGET} (on the injected clock), well inside the job's
 * ShedLock {@code lockAtMostFor} of 10 minutes. Polls and sends are read by two bounded queries, so polls never
 * starve sends; with nothing due a run is those two indexed queries.
 */
@Slf4j
@Component
public class KsefSubmissionProcessor {

    /** No new work is started after this long (KSeF requests time out after 30 s; ShedLock holds 10 min). */
    static final Duration RUN_BUDGET = Duration.ofMinutes(8);
    /** Due polls ({@code SENT}, {@code UPO_PENDING}) read per run. */
    static final int POLL_LIMIT = 200;
    /** Due sends ({@code QUEUED}) read per run, besides the polls: polls never starve sends. */
    static final int SEND_LIMIT = 500;
    /** KSeF statuses 500/550 ("try again"): after this many the invoice is rejected with that status. */
    static final int STATUS_RETRY_MAX = 3;
    /** How long after the acceptance a missing UPO is still asked for; then the submission ends without one. */
    static final Duration UPO_CAP = Duration.ofHours(24);
    private static final Set<SubmissionState> POLLS = EnumSet.of(SubmissionState.SENT, SubmissionState.UPO_PENDING);
    private static final Set<SubmissionState> SENDS = EnumSet.of(SubmissionState.QUEUED);
    /** {@code last_error_code} of a submission whose outcome could not be recorded (it is asked again later). */
    static final String NOT_RECORDED = "KSEF_OUTCOME_NOT_RECORDED";

    /** What a run did. */
    public record Run(int polled, int sent) {
        static final Run NONE = new Run(0, 0);
    }

    /** The token a company signed in with (its refresh token survives refreshes) and the certificate it used. */
    private record Known(String refreshToken, String fingerprint) {
    }

    /** A failed call: transient (network, 429, 5xx) or a CONTEXT refusal (credentials, rights, session). */
    record Failure(String code, String text, Duration retryAfter, boolean transientFailure) {
    }

    /** A submission and its invoice as read before a KSeF call. */
    private record Snapshot(UUID id, long version, SubmissionState state, UUID companyId, UUID invoiceId,
                            String number, int attempts, int statusRetries, Instant firstAttemptAt, String sessionRef,
                            String invoiceRef, String ksefNumber, Instant acceptedAt, String xmlSha256, byte[] xml,
                            InvoiceKind kind, String faKind, UUID salesOrderId, UUID correctsInvoiceId,
                            KsefStatus ksefStatus) {
    }

    /** What recording a rejection needs from outside billing (the order gross), read before its transaction. */
    private record Prepared(BigDecimal orderGross, RuntimeException error) {
        static final Prepared NOTHING = new Prepared(null, null);
    }

    @FunctionalInterface
    private interface Change {
        void apply(KsefSubmission sub, Invoice inv, Instant now);
    }

    private final KsefSubmissionRepository submissions;
    private final InvoiceRepository invoices;
    private final InvoiceDocumentRepository documents;
    private final KsefSettingsRepository settingsRepository;
    private final KsefSettingsService settings;
    private final KsefTokenCache tokens;
    private final ObjectProvider<KsefGateway> gateways;
    private final KsefEvents events;
    private final KsefPdfRefresh pdf;
    private final KsefProperties properties;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;
    private final Map<UUID, Known> known = new ConcurrentHashMap<>();

    public KsefSubmissionProcessor(KsefSubmissionRepository submissions, InvoiceRepository invoices,
                                   InvoiceDocumentRepository documents, KsefSettingsRepository settingsRepository,
                                   KsefSettingsService settings, KsefTokenCache tokens,
                                   ObjectProvider<KsefGateway> gateways, KsefEvents events, KsefPdfRefresh pdf,
                                   KsefProperties properties, Clock clock, PlatformTransactionManager transactions) {
        this.submissions = submissions;
        this.invoices = invoices;
        this.documents = documents;
        this.settingsRepository = settingsRepository;
        this.settings = settings;
        this.tokens = tokens;
        this.gateways = gateways;
        this.events = events;
        this.pdf = pdf;
        this.properties = properties;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
        this.readTx = new TransactionTemplate(transactions);
        this.readTx.setReadOnly(true);
    }

    /** One run; does nothing without a gateway ({@code mode=off}). */
    public Run runOnce() {
        KsefGateway gateway = gateways.getIfAvailable();
        if (gateway == null) {
            return Run.NONE;
        }
        Instant start = clock.instant();
        List<KsefSubmissionRepository.Due> polls = submissions.findDue(POLLS, start, PageRequest.of(0, POLL_LIMIT));
        List<KsefSubmissionRepository.Due> sends = submissions.findDue(SENDS, start, PageRequest.of(0, SEND_LIMIT));
        if (polls.isEmpty() && sends.isEmpty()) {
            return Run.NONE;
        }
        int polled = 0;
        for (KsefSubmissionRepository.Due d : polls) {
            if (exhausted(start)) {
                break;
            }
            guarded(d.getId(), () -> poll(gateway, d.getId()));
            polled++;
        }
        Map<UUID, List<KsefSubmissionRepository.Due>> queued = new LinkedHashMap<>();
        sends.forEach(d -> queued.computeIfAbsent(d.getCompanyId(), k -> new ArrayList<>()).add(d));
        int sent = 0;
        int companiesLeft = queued.size();
        for (Map.Entry<UUID, List<KsefSubmissionRepository.Due>> e : queued.entrySet()) {
            if (exhausted(start)) {
                log.info("KSeF job: run budget used up, {} compan(ies) left for the next run", companiesLeft);
                break;
            }
            companiesLeft--;
            List<UUID> due = e.getValue().stream()
                    .sorted(Comparator.comparing(KsefSubmissionRepository.Due::getIssuedAt)
                            .thenComparing(KsefSubmissionRepository.Due::getNumber))
                    .map(KsefSubmissionRepository.Due::getId)
                    .toList();
            int[] n = new int[1];
            guarded(e.getKey(), () -> n[0] = sendCompany(gateway, e.getKey(), due, start));
            sent += n[0];
        }
        return new Run(polled, sent);
    }

    /** A failure nobody expected (a concurrent settings change, a bug) costs one item, never the whole run. */
    private void guarded(UUID id, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.warn("KSeF job: {} skipped this run ({})", id,
                    e instanceof DomainException d ? d.getCode() : e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------------------------------------ polling

    private void poll(KsefGateway gateway, UUID id) {
        Snapshot s = read(id);
        if (s == null) {
            return;
        }
        if (s.state() == SubmissionState.SENT) {
            pollStatus(gateway, s);
        } else if (s.state() == SubmissionState.UPO_PENDING) {
            fetchUpo(gateway, s);
        }
    }

    private void pollStatus(KsefGateway gateway, Snapshot s) {
        InvoiceStatus status;
        try {
            status = tokens.withToken(s.companyId(), login(gateway, s.companyId()),
                    t -> gateway.status(t, s.sessionRef(), s.invoiceRef()));
        } catch (KsefException | DomainException e) {
            recordFailure(s, failure(e));
            return;
        }
        Outcome outcome = KsefStateMachine.outcomeOf(status);
        switch (outcome) {
            case PROCESSING -> record(s, (sub, inv, now) -> {
                sub.setState(KsefStateMachine.apply(sub.getState(), Outcome.PROCESSING));
                sub.setAttempts(sub.getAttempts() + 1);
                sub.setNextAttemptAt(KsefRetryPolicy.next(sub.getAttempts(), sub.getFirstAttemptAt(), now, null, true)
                        .orElseThrow());
            });
            case DUPLICATE_UNRESOLVED -> recordDuplicateUnresolved(s, status);
            case ACCEPTED -> {
                String number = status.accepted() ? status.ksefNumber() : status.originalKsefNumber();
                String upoSession = status.accepted() ? s.sessionRef() : status.originalSessionReference().orElseThrow();
                if (recordAccepted(s, number, upoSession)) {
                    Snapshot next = read(s.id());
                    if (next != null && next.state() == SubmissionState.UPO_PENDING) {
                        fetchUpo(gateway, next);
                    }
                }
            }
            case RESEND -> recordResend(s, status);
            default -> recordRejected(s, "KSEF_" + status.code(), describe(status));
        }
    }

    private void recordDuplicateUnresolved(Snapshot s, InvoiceStatus status) {
        Prepared p = KsefRetryPolicy.next(s.attempts() + 1, s.firstAttemptAt(), clock.instant(), null, false).isEmpty()
                ? prepare(s) : Prepared.NOTHING;
        if (p.error() != null) {
            backOff(s, p.error());
            return;
        }
        record(s, p.orderGross(), (sub, inv, now) -> {
            sub.setAttempts(sub.getAttempts() + 1);
            Optional<Instant> next = KsefRetryPolicy.next(sub.getAttempts(), sub.getFirstAttemptAt(), now, null, false);
            if (next.isEmpty()) {
                giveUp(sub, inv, KsefSubmissions.DUPLICATE_UNRESOLVED, "KSeF reports the document as a duplicate (440)"
                        + " without naming the original invoice; " + describe(status));
                return;
            }
            sub.setState(KsefStateMachine.apply(sub.getState(), Outcome.DUPLICATE_UNRESOLVED));
            sub.setNextAttemptAt(next.get());
            error(sub, "KSEF_" + status.code(), describe(status));
        });
    }

    private boolean recordAccepted(Snapshot s, String number, String upoSession) {
        return record(s, (sub, inv, now) -> {
            sub.setState(KsefStateMachine.apply(sub.getState(), Outcome.ACCEPTED));
            sub.setSessionRef(upoSession);
            sub.setAttempts(0);
            sub.setNextAttemptAt(now);
            error(sub, null, null);
            inv.setKsefNumber(number);
            inv.setKsefAcceptedAt(now);
            if (inv.getKsefReference() == null) {
                inv.setKsefReference(sub.getInvoiceRef());
            }
            inv.setKsefErrorCode(null);
            inv.setKsefErrorText(null);
            log.info("Invoice {} accepted by KSeF: {}", inv.getNumber(), number);
        });
    }

    private void recordResend(Snapshot s, InvoiceStatus status) {
        if (s.statusRetries() + 1 >= STATUS_RETRY_MAX) {
            recordRejected(s, "KSEF_" + status.code(), describe(status));
            return;
        }
        record(s, (sub, inv, now) -> {
            sub.setStatusRetries(sub.getStatusRetries() + 1);
            sub.setState(KsefStateMachine.apply(sub.getState(), Outcome.RESEND));
            sub.setAttempts(0);
            sub.setFirstAttemptAt(null);
            sub.setNextAttemptAt(KsefRetryPolicy.next(sub.getStatusRetries(), null, now, null, false).orElseThrow());
            error(sub, "KSEF_" + status.code(), describe(status));
            log.info("KSeF asks to send invoice {} again ({}), retry {} of {}", inv.getNumber(), status.code(),
                    sub.getStatusRetries(), STATUS_RETRY_MAX - 1);
        });
    }

    private void fetchUpo(KsefGateway gateway, Snapshot s) {
        Optional<byte[]> upo;
        Failure failure = null;
        try {
            upo = tokens.withToken(s.companyId(), login(gateway, s.companyId()),
                    t -> gateway.upo(t, s.sessionRef(), s.ksefNumber()));
        } catch (KsefException | DomainException e) {
            upo = Optional.empty();
            failure = failure(e);
        }
        Optional<byte[]> found = upo;
        Failure f = failure;
        record(s, (sub, inv, now) -> {
            if (found.isPresent()) {
                InvoiceDocument.Key key = new InvoiceDocument.Key(inv.getId(), InvoiceDocument.UPO);
                if (!documents.existsById(key)) {
                    InvoiceDocument doc = new InvoiceDocument();
                    doc.setInvoiceId(inv.getId());
                    doc.setDocKind(InvoiceDocument.UPO);
                    doc.setContent(found.get());
                    doc.setSha256(sha256(found.get()));
                    doc.setCreatedAt(now);
                    documents.save(doc);
                }
                sub.setState(KsefStateMachine.apply(sub.getState(), Outcome.UPO_STORED));
                error(sub, null, null);
                return;
            }
            sub.setAttempts(sub.getAttempts() + 1);
            if (f != null) {
                error(sub, f.code(), f.text());
            }
            Instant accepted = inv.getKsefAcceptedAt() == null ? now : inv.getKsefAcceptedAt();
            if (!now.isBefore(accepted.plus(UPO_CAP))) {
                sub.setState(KsefStateMachine.apply(sub.getState(), Outcome.UPO_ABANDONED));
                log.info("No UPO for invoice {} within {} of its acceptance: finished without one", inv.getNumber(),
                        UPO_CAP);
                return;
            }
            sub.setState(KsefStateMachine.apply(sub.getState(), Outcome.TRANSIENT));
            sub.setNextAttemptAt(KsefRetryPolicy.next(sub.getAttempts(), null, now,
                    f == null ? null : f.retryAfter(), true).orElseThrow());
        });
    }

    // ------------------------------------------------------------------------------------------------ sending

    /**
     * Sends one company's due documents (in issue order, at most {@code batch-size}) in one session; returns how many
     * KSeF took. When a failure stops the batch, the company's other due documents wait as long as the failed one,
     * so a later invoice never overtakes an earlier one.
     */
    private int sendCompany(KsefGateway gateway, UUID company, List<UUID> due, Instant start) {
        List<UUID> batch = due.subList(0, Math.min(due.size(), properties.batchSize()));
        Supplier<AccessToken> login = login(gateway, company);
        String fingerprint;
        OnlineSession[] session = new OnlineSession[1];
        try {
            fingerprint = signIn(company, login);
            if (fingerprint == null) {
                log.info("KSeF credentials of company {} are changing: its documents wait for the next run", company);
                return 0;
            }
            session[0] = tokens.withToken(company, login, gateway::openSession);
        } catch (KsefException | DomainException e) {
            Failure f = failure(e);
            log.info("KSeF sign-in or session of company {} failed ({}): {} document(s) back off", company, f.code(),
                    batch.size());
            for (UUID id : batch) {
                Snapshot s = read(id);
                if (s != null && s.state() == SubmissionState.QUEUED) {
                    recordFailure(s, f);
                }
            }
            holdBackAll(due);
            return 0;
        }
        int sent = 0;
        boolean reopened = false;
        try {
            for (int i = 0; i < batch.size(); i++) {
                UUID id = batch.get(i);
                if (exhausted(start)) {
                    break;
                }
                if (!Objects.equals(fingerprint, storedFingerprint(company))) {
                    log.info("KSeF credentials of company {} changed during the run: the rest waits", company);
                    break;
                }
                Snapshot s = read(id);
                if (s == null || s.state() != SubmissionState.QUEUED) {
                    continue;
                }
                if (s.xml() == null || s.xmlSha256() == null || !s.xmlSha256().equals(sha256(s.xml()))) {
                    log.warn("Stored FA(3) document of invoice {} does not match its xml_sha256: not sent", s.number());
                    recordRejected(s, KsefSubmissions.XML_MISMATCH, "The stored FA(3) document is missing or does not"
                            + " match its recorded SHA-256; it is never rebuilt");
                    continue;
                }
                try {
                    String ref = send(gateway, company, login, session[0], s.xml());
                    sent += recordSent(s, session[0].reference(), ref) ? 1 : 0;
                } catch (KsefRejectedException e) {
                    if (KsefExceptions.SESSION_GONE.equals(e.code()) && !reopened) {
                        // the API's documented 404 for a closed or expired session (live TEST answers 500: below)
                        reopened = true;
                        log.info("KSeF session of company {} is gone: opening a new one", company);
                        try {
                            session[0] = tokens.withToken(company, login, gateway::openSession);
                            String ref = send(gateway, company, login, session[0], s.xml());
                            sent += recordSent(s, session[0].reference(), ref) ? 1 : 0;
                            continue;
                        } catch (KsefRejectedException again) {
                            e = again;
                        } catch (KsefException | DomainException again) {
                            recordFailure(s, failure(again));
                            holdBack(due, i);
                            break;
                        }
                    }
                    if (e.scope() == KsefRejectedException.Scope.INVOICE) {
                        recordRejected(s, e.code(), e.text());
                        continue;
                    }
                    recordFailure(s, failure(e));
                    holdBack(due, i);
                    break;
                } catch (KsefTransientException | DomainException e) {
                    RuntimeException cause = e;
                    if (e instanceof KsefTransientException t && KsefExceptions.SEND_SERVER_ERROR.equals(t.code())) {
                        // live KSeF TEST answers 500 for a send into a closed or expired session: the session is
                        // dropped, a new one opened and the document sent once more within this attempt
                        log.info("KSeF answered 500 to invoice {} of company {}: opening a new session, sending once more",
                                s.number(), company);
                        OnlineSession dropped = session[0];
                        try {
                            session[0] = tokens.withToken(company, login, gateway::openSession);
                            close(gateway, company, login, dropped);
                            String ref = send(gateway, company, login, session[0], s.xml());
                            sent += recordSent(s, session[0].reference(), ref) ? 1 : 0;
                            continue;
                        } catch (KsefRejectedException again) {
                            if (again.scope() == KsefRejectedException.Scope.INVOICE) {
                                recordRejected(s, again.code(), again.text());
                                continue;
                            }
                            cause = again;
                        } catch (KsefException | DomainException again) {
                            cause = again; // a 500 again stays transient: back off as for any 5xx
                        }
                    }
                    // network, 429, 5xx, or the company's credentials/session (e.g. a re-login refused): a CONTEXT
                    // failure — back off and stop this company's batch
                    recordFailure(s, failure(cause));
                    holdBack(due, i);
                    break;
                }
            }
        } finally {
            close(gateway, company, login, session[0]);
        }
        return sent;
    }

    /**
     * The company's due documents after {@code due[failed]} (which just backed off) wait at least as long as it, so
     * the issue order holds on the next run. Nothing when it did not stay queued (given up, or changed meanwhile).
     */
    private void holdBack(List<UUID> due, int failed) {
        if (failed + 1 >= due.size()) {
            return;
        }
        try {
            tx.executeWithoutResult(status -> {
                KsefSubmission first = submissions.findById(due.get(failed)).orElse(null);
                if (first == null || first.getState() != SubmissionState.QUEUED) {
                    return;
                }
                Instant until = first.getNextAttemptAt();
                for (UUID id : due.subList(failed + 1, due.size())) {
                    submissions.findById(id).filter(sub -> sub.getState() == SubmissionState.QUEUED
                            && sub.getNextAttemptAt().isBefore(until)).ifPresent(sub -> sub.setNextAttemptAt(until));
                }
            });
        } catch (RuntimeException e) {
            log.info("KSeF job: issue order of the documents after {} not held back ({})", due.get(failed),
                    e.getClass().getSimpleName());
        }
    }

    /**
     * After a sign-in or session failure every due QUEUED document of the company waits as long as the one that backs
     * off longest (the batch's documents had different attempt counts, so different pauses; the rest of the company's
     * queue none), so the next run signs in once for all of them and not once per pause.
     */
    private void holdBackAll(List<UUID> due) {
        try {
            tx.executeWithoutResult(status -> {
                List<KsefSubmission> queued = due.stream().map(id -> submissions.findById(id).orElse(null))
                        .filter(sub -> sub != null && sub.getState() == SubmissionState.QUEUED).toList();
                queued.stream().map(KsefSubmission::getNextAttemptAt).max(Comparator.naturalOrder())
                        .ifPresent(until -> queued.stream().filter(sub -> sub.getNextAttemptAt().isBefore(until))
                                .forEach(sub -> sub.setNextAttemptAt(until)));
            });
        } catch (RuntimeException e) {
            log.info("KSeF job: the company's documents not held back together after a sign-in failure ({})",
                    e.getClass().getSimpleName());
        }
    }

    private String send(KsefGateway gateway, UUID company, Supplier<AccessToken> login, OnlineSession session,
                        byte[] xml) {
        return tokens.withToken(company, login, t -> gateway.sendInvoice(t, session, xml));
    }

    private void close(KsefGateway gateway, UUID company, Supplier<AccessToken> login, OnlineSession session) {
        if (session == null) {
            return;
        }
        try {
            tokens.withToken(company, login, t -> {
                gateway.closeSession(t, session.reference());
                return null;
            });
        } catch (KsefException | DomainException e) {
            // statuses stay pollable; KSeF closes an idle session itself after 12 h
            log.info("KSeF session {} of company {} not closed: {}", session.reference(), company,
                    e instanceof KsefException k ? k.code() : ((DomainException) e).getCode());
        }
    }

    private boolean recordSent(Snapshot s, String sessionRef, String invoiceRef) {
        return record(s, (sub, inv, now) -> {
            sub.setState(KsefStateMachine.apply(sub.getState(), Outcome.SENT));
            sub.setSessionRef(sessionRef);
            sub.setInvoiceRef(invoiceRef);
            if (sub.getFirstAttemptAt() == null) {
                sub.setFirstAttemptAt(now);
            }
            sub.setAttempts(0);
            sub.setNextAttemptAt(now);
            error(sub, null, null);
            inv.setKsefReference(invoiceRef);
            log.info("Invoice {} sent to KSeF: {}", inv.getNumber(), invoiceRef);
        });
    }

    // ------------------------------------------------------------------------------------------------ credentials

    /**
     * The fingerprint of the certificate the company's token was signed in with, when it is the stored one; null
     * when that cannot be established (credentials changing): the company waits for the next run.
     */
    private String signIn(UUID company, Supplier<AccessToken> login) {
        AccessToken token = tokens.token(company, login);
        String stored = storedFingerprint(company);
        if (matches(known.get(company), token, stored)) {
            return stored;
        }
        tokens.invalidate(company, token); // signed in elsewhere or with older credentials: sign in again
        token = tokens.token(company, login);
        stored = storedFingerprint(company);
        return matches(known.get(company), token, stored) ? stored : null;
    }

    private static boolean matches(Known k, AccessToken token, String stored) {
        return k != null && stored != null && stored.equals(k.fingerprint())
                && Objects.equals(k.refreshToken(), token.refreshToken());
    }

    /** Signs in with the company's credentials and remembers which certificate the token belongs to. */
    private Supplier<AccessToken> login(KsefGateway gateway, UUID company) {
        return () -> {
            KsefCredentials credentials = settings.credentials(company);
            String fingerprint = fingerprint(credentials.certificate());
            AccessToken token = gateway.authenticate(credentials);
            known.put(company, new Known(token.refreshToken(), fingerprint));
            return token;
        };
    }

    private String storedFingerprint(UUID company) {
        return settingsRepository.findById(company).map(KsefSettings::getCertificateFingerprint).orElse(null);
    }

    // ------------------------------------------------------------------------------------------------ recording

    /**
     * A failed call (no answer about the document): back off; give up only without an invoice reference — always as
     * {@code KSEF_UNREACHABLE} (decision 13: the invoice is not at fault), the last error named in the text.
     */
    private void recordFailure(Snapshot s, Failure f) {
        Instant now0 = clock.instant();
        boolean givesUp = KsefRetryPolicy.next(s.attempts() + 1, s.firstAttemptAt() == null ? now0 : s.firstAttemptAt(),
                now0, f.retryAfter(), s.state() != SubmissionState.QUEUED).isEmpty();
        Prepared p = givesUp ? prepare(s) : Prepared.NOTHING;
        if (p.error() != null) {
            backOff(s, p.error());
            return;
        }
        record(s, p.orderGross(), (sub, inv, now) -> {
            sub.setAttempts(sub.getAttempts() + 1);
            error(sub, f.code(), f.text());
            if (sub.getState() == SubmissionState.QUEUED && sub.getFirstAttemptAt() == null) {
                sub.setFirstAttemptAt(now);
            }
            boolean hasInvoice = sub.getState() != SubmissionState.QUEUED;
            Optional<Instant> next = KsefRetryPolicy.next(sub.getAttempts(), sub.getFirstAttemptAt(), now,
                    f.retryAfter(), hasInvoice);
            if (next.isEmpty()) {
                giveUp(sub, inv, KsefSubmissions.UNREACHABLE, unreachableText(f));
                return;
            }
            sub.setState(KsefStateMachine.apply(sub.getState(), Outcome.TRANSIENT));
            sub.setNextAttemptAt(next.get());
            log.info("KSeF {} of invoice {} failed ({}), next attempt at {}", sub.getState() == SubmissionState.QUEUED
                    ? "send" : "poll", inv.getNumber(), f.code(), next.get());
        });
    }

    /** "KSeF could not be reached for 24 h; last error: …" — what the user reads on a given-up invoice. */
    static String unreachableText(Failure f) {
        String detail = f.text() == null || f.text().isBlank() || f.text().equals(f.code()) ? "" : " (" + f.text() + ")";
        return "KSeF could not be reached for " + KsefRetryPolicy.GIVE_UP_AFTER.toHours() + " h; last error: "
                + f.code() + detail + (f.transientFailure()
                ? " — KSeF or the network was unavailable; send it again"
                : " — check the KSeF settings of the company, then send it again");
    }

    private void recordRejected(Snapshot s, String code, String text) {
        Prepared p = prepare(s);
        if (p.error() != null) {
            backOff(s, p.error());
            return;
        }
        record(s, p.orderGross(), (sub, inv, now) -> {
            if (sub.getFirstAttemptAt() == null) {
                sub.setFirstAttemptAt(now);
            }
            reject(sub, inv, Outcome.REJECTED, code, text);
            log.info("Invoice {} rejected by KSeF: {}", inv.getNumber(), code);
        });
    }

    private void giveUp(KsefSubmission sub, Invoice inv, String code, String text) {
        reject(sub, inv, Outcome.GIVE_UP, code, text);
        log.info("KSeF submission of invoice {} given up: {}", inv.getNumber(), code);
    }

    private static void reject(KsefSubmission sub, Invoice inv, Outcome outcome, String code, String text) {
        sub.setState(KsefStateMachine.apply(sub.getState(), outcome));
        error(sub, code, text);
        inv.setKsefErrorCode(sub.getLastErrorCode());
        inv.setKsefErrorText(sub.getLastErrorText());
    }

    private static void error(KsefSubmission sub, String code, String text) {
        sub.setLastErrorCode(KsefSubmissions.text(code, KsefSubmissions.ERROR_CODE_MAX));
        sub.setLastErrorText(KsefSubmissions.text(text, KsefSubmissions.ERROR_TEXT_MAX));
    }

    /**
     * Applies {@code change} to the submission read as {@code s} — only while its {@code version} is still the one
     * read — and follows the invoice's {@code ksef_status}: one event per actual change, the PDF re-rendered on
     * acceptance. Never throws: a failure is logged and the submission stays as it was (it is due again).
     */
    private boolean record(Snapshot s, Change change) {
        return record(s, null, change);
    }

    /**
     * As {@link #record(Snapshot, Change)}, with the order gross a change into {@code REJECTED} of an advance needs
     * (prepared before). The transaction takes the order lock first — the one issue, cancel, correction and retry
     * take before touching the invoice — so the coverage it computes is the order's, and the lock order is the same
     * everywhere. A failure other than a lost optimistic lock backs the submission off in its own transaction: a row
     * never stays due after an error.
     */
    private boolean record(Snapshot s, BigDecimal orderGross, Change change) {
        try {
            return Boolean.TRUE.equals(tx.execute(status -> {
                events.lockOrder(s.invoiceId(), s.salesOrderId(), s.correctsInvoiceId());
                KsefSubmission sub = submissions.findById(s.id()).orElse(null);
                if (sub == null || sub.getVersion() != s.version()) {
                    log.info("KSeF submission of invoice {} changed meanwhile: outcome not recorded", s.number());
                    return false;
                }
                Invoice inv = invoices.findById(s.invoiceId()).orElseThrow();
                KsefStatus before = inv.getKsefStatus();
                Instant now = clock.instant();
                change.apply(sub, inv, now);
                sub.setUpdatedAt(now);
                inv.setKsefStatus(sub.getState().ksefStatus());
                if (inv.getKsefStatus() != before) {
                    events.statusChanged(inv, before, orderGross);
                    if (inv.getKsefStatus() == KsefStatus.ACCEPTED) {
                        pdf.afterAcceptance(inv);
                    }
                }
                return true;
            }));
        } catch (OptimisticLockingFailureException e) {
            log.info("KSeF submission of invoice {} changed meanwhile: outcome not recorded", s.number());
            return false;
        } catch (RuntimeException e) {
            log.warn("KSeF outcome of invoice {} not recorded ({}): it is tried again later", s.number(),
                    e instanceof DomainException d ? d.getCode() : e.getClass().getSimpleName());
            backOff(s, e);
            return false;
        }
    }

    /**
     * The order gross recording {@code s} as REJECTED needs, asked outside any transaction; nothing when the change
     * does not carry the coverage; the error when inventory cannot answer (the caller then backs off).
     */
    private Prepared prepare(Snapshot s) {
        if (!KsefEvents.needsCoverage(s.kind(), s.faKind(), s.salesOrderId(), s.ksefStatus(), KsefStatus.REJECTED)) {
            return Prepared.NOTHING;
        }
        try {
            return new Prepared(events.prepare(s.companyId(), s.salesOrderId()), null);
        } catch (RuntimeException e) {
            log.info("KSeF outcome of invoice {} waits: the order's advance coverage cannot be read now ({})",
                    s.number(), e instanceof DomainException d ? d.getCode() : e.getClass().getSimpleName());
            return new Prepared(null, e);
        }
    }

    /**
     * An outcome that could not be recorded now: the submission keeps its state (a known status is asked again, not
     * resent) and is due again after the normal backoff. In its own small transaction; nothing when it changed
     * meanwhile or is gone.
     */
    private void backOff(Snapshot s, RuntimeException cause) {
        try {
            tx.executeWithoutResult(status -> {
                KsefSubmission sub = submissions.findById(s.id()).orElse(null);
                if (sub == null || sub.getVersion() != s.version()) {
                    return;
                }
                Instant now = clock.instant();
                sub.setAttempts(sub.getAttempts() + 1);
                if (sub.getState() == SubmissionState.QUEUED && sub.getFirstAttemptAt() == null) {
                    sub.setFirstAttemptAt(now);
                }
                sub.setNextAttemptAt(now.plus(KsefRetryPolicy.pause(sub.getAttempts())));
                String why = cause instanceof DomainException d ? d.getCode() : cause.getClass().getSimpleName();
                error(sub, NOT_RECORDED, "The outcome could not be recorded (" + why + "); asked again later");
                sub.setUpdatedAt(now);
                Instant first = sub.getFirstAttemptAt();
                if (first != null && !now.isBefore(first.plus(KsefRetryPolicy.GIVE_UP_AFTER))) {
                    // the point where a plain failure would be given up: an operator has to look at it
                    log.error("KSeF outcome of submission {} (invoice {}) still cannot be recorded {} after its first"
                                    + " attempt ({}); attempt {}", sub.getId(), s.number(), KsefRetryPolicy.GIVE_UP_AFTER,
                            why, sub.getAttempts());
                } else {
                    log.warn("KSeF outcome of submission {} (invoice {}) not recorded ({}); attempt {}, asked again at {}",
                            sub.getId(), s.number(), why, sub.getAttempts(), sub.getNextAttemptAt());
                }
            });
        } catch (RuntimeException e) {
            log.warn("KSeF submission of invoice {} not backed off ({})", s.number(), e.getClass().getSimpleName());
        }
    }

    private Snapshot read(UUID id) {
        return readTx.execute(status -> {
            KsefSubmission sub = submissions.findById(id).orElse(null);
            if (sub == null) {
                return null;
            }
            Invoice inv = invoices.findById(sub.getInvoiceId()).orElseThrow();
            byte[] xml = sub.getState() != SubmissionState.QUEUED ? null
                    : documents.findById(new InvoiceDocument.Key(inv.getId(), InvoiceDocument.XML))
                    .map(InvoiceDocument::getContent).orElse(null);
            return new Snapshot(sub.getId(), sub.getVersion(), sub.getState(), sub.getCompanyId(), inv.getId(),
                    inv.getNumber(), sub.getAttempts(), sub.getStatusRetries(), sub.getFirstAttemptAt(),
                    sub.getSessionRef(), sub.getInvoiceRef(), inv.getKsefNumber(), inv.getKsefAcceptedAt(),
                    inv.getXmlSha256(), xml, inv.getKind(), inv.getFaKind(), inv.getSalesOrderId(),
                    inv.getCorrectsInvoiceId(), inv.getKsefStatus());
        });
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static Failure failure(RuntimeException e) {
        if (e instanceof KsefTransientException t) {
            return new Failure(t.code(), t.code(), t.retryAfter(), true);
        }
        if (e instanceof KsefRejectedException r) {
            return new Failure(r.code(), r.text(), null, false);
        }
        DomainException d = (DomainException) e;
        return new Failure(d.getCode(), d.getMessage(), null, false);
    }

    /** KSeF's description and details of a status, without the original-session marker of a 440. */
    static String describe(InvoiceStatus status) {
        StringBuilder out = new StringBuilder(status.description() == null ? "" : status.description());
        for (String d : status.details()) {
            if (!d.startsWith(InvoiceStatus.ORIGINAL_SESSION_PREFIX) && !d.isBlank()) {
                out.append(out.isEmpty() ? "" : "; ").append(d);
            }
        }
        return out.isEmpty() ? "KSeF status " + status.code() : out.toString();
    }

    /** The run budget, on the injected clock. */
    private boolean exhausted(Instant start) {
        return clock.instant().isAfter(start.plus(RUN_BUDGET));
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String fingerprint(X509Certificate certificate) {
        try {
            return sha256(certificate.getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("KSeF certificate fingerprint failed");
        }
    }
}
