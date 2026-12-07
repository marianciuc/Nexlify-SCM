package com.marianciuc.nexifly.billing.ksef;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * {@code InvoiceKsefStatusChanged} v1 on {@code billing-events}, written through the outbox in the transaction that
 * changes the invoice's {@code ksef_status} — exactly once per actual change (the status an invoice is issued with is
 * carried by {@code DirectInvoiceIssued}, not by this event). Kafka key = {@code salesOrderId} when the invoice has
 * one (aggregate {@code SalesOrder}: inventory needs the per-order ordering of all direct-invoice events), else
 * {@code invoiceId} (aggregate {@code Invoice}); tenant = the issuing company.
 *
 * <p>{@code coveredByAdvances} is non-null only for an ADVANCE or a KOR_ZAL that moves into or out of
 * {@code REJECTED}: it is then the order's coverage after the change as the advance ledger computes it
 * ({@link KsefCoverage}). A REJECTED ADVANCE does not count toward the coverage, so its event may move it. A KOR_ZAL
 * counts in the ledger while it is not cancelled, whatever its KSeF status, so its event repeats the unchanged
 * coverage; while it is REJECTED nothing can be built on it (no VAT or settlement invoice of the order, no further
 * correction of the advance) until it is sent again or cancelled — the cancel event then carries the coverage without
 * it. Every other change carries null (the coverage did not move).
 */
@Component
public class KsefEvents {

    public static final String TOPIC = "billing-events";
    public static final String STATUS_CHANGED = "InvoiceKsefStatusChanged";

    private final OutboxWriter outbox;
    private final ObjectProvider<KsefCoverage> coverage;

    public KsefEvents(OutboxWriter outbox, ObjectProvider<KsefCoverage> coverage) {
        this.outbox = outbox;
        this.coverage = coverage;
    }

    /** Thrown when the coverage is needed but was not prepared: nothing is written, the caller backs off. */
    public static final class CoverageNotPrepared extends IllegalStateException {
        CoverageNotPrepared(String number) {
            super("The advance coverage of invoice " + number + " was not prepared");
        }
    }

    /**
     * A user's change (manual retry), already under the order lock: the order's gross is asked for here.
     *
     * @param before the invoice's {@code ksef_status} before the change (its new one is already set)
     */
    public void statusChanged(Invoice inv, KsefStatus before) {
        BigDecimal gross = null;
        if (needsCoverage(inv.getKind(), inv.getFaKind(), inv.getSalesOrderId(), before, inv.getKsefStatus())) {
            gross = prepare(inv.getIssuerCompanyId(), inv.getSalesOrderId());
        }
        statusChanged(inv, before, gross);
    }

    /**
     * The job's change: {@code orderGross} prepared outside the transaction ({@link #prepare}) when
     * {@link #needsCoverage} — missing then → {@link CoverageNotPrepared}, nothing written.
     */
    public void statusChanged(Invoice inv, KsefStatus before, BigDecimal orderGross) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("invoiceId", inv.getId());
        p.put("invoiceNumber", inv.getNumber());
        p.put("kind", inv.getKind().name());
        p.put("companyId", inv.getIssuerCompanyId());
        p.put("salesOrderId", inv.getSalesOrderId());
        p.put("ksefStatus", inv.getKsefStatus().name());
        p.put("ksefNumber", inv.getKsefNumber());
        p.put("errorCode", inv.getKsefStatus() == KsefStatus.REJECTED ? inv.getKsefErrorCode() : null);
        p.put("coveredByAdvances", coverage(inv, before, orderGross));
        UUID order = inv.getSalesOrderId();
        outbox.write(order != null ? "SalesOrder" : "Invoice", order != null ? order : inv.getId(), TOPIC,
                STATUS_CHANGED, 1, inv.getIssuerCompanyId(), p);
    }

    /** Whether a change from {@code before} to {@code after} carries the order's coverage (and needs it prepared). */
    public static boolean needsCoverage(InvoiceKind kind, String faKind, UUID salesOrderId, KsefStatus before,
                                        KsefStatus after) {
        boolean crossesRejected = (before == KsefStatus.REJECTED) != (after == KsefStatus.REJECTED);
        return salesOrderId != null && crossesRejected && (kind == InvoiceKind.ADVANCE || "KOR_ZAL".equals(faKind));
    }

    /** The order's gross for {@link #statusChanged(Invoice, KsefStatus, BigDecimal)}; asks inventory, may throw. */
    public BigDecimal prepare(UUID companyId, UUID salesOrderId) {
        KsefCoverage c = coverage.getIfAvailable();
        return c == null ? null : c.orderGross(companyId, salesOrderId);
    }

    /** The order lock (see {@link KsefCoverage#lockOrder}); nothing without the direct module. */
    void lockOrder(UUID invoiceId, UUID salesOrderId, UUID correctsInvoiceId) {
        KsefCoverage c = coverage.getIfAvailable();
        if (c != null) {
            c.lockOrder(invoiceId, salesOrderId, correctsInvoiceId);
        }
    }

    private Boolean coverage(Invoice inv, KsefStatus before, BigDecimal orderGross) {
        if (!needsCoverage(inv.getKind(), inv.getFaKind(), inv.getSalesOrderId(), before, inv.getKsefStatus())) {
            return null;
        }
        KsefCoverage c = coverage.getIfAvailable();
        if (c == null) {
            return null;
        }
        if (orderGross == null) {
            throw new CoverageNotPrepared(inv.getNumber());
        }
        return c.coverageAfter(inv, orderGross);
    }
}
