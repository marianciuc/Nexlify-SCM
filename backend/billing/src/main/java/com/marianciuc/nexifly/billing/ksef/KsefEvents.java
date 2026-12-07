package com.marianciuc.nexifly.billing.ksef;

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
 * {@code REJECTED} (a rejected advance does not count toward the order's coverage): it is then the order's coverage
 * after the change, from {@link KsefCoverage}. Every other change carries null (the coverage did not move).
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

    /** @param before the invoice's {@code ksef_status} before the change (its new one is already set) */
    public void statusChanged(Invoice inv, KsefStatus before) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("invoiceId", inv.getId());
        p.put("invoiceNumber", inv.getNumber());
        p.put("kind", inv.getKind().name());
        p.put("companyId", inv.getIssuerCompanyId());
        p.put("salesOrderId", inv.getSalesOrderId());
        p.put("ksefStatus", inv.getKsefStatus().name());
        p.put("ksefNumber", inv.getKsefNumber());
        p.put("errorCode", inv.getKsefStatus() == KsefStatus.REJECTED ? inv.getKsefErrorCode() : null);
        p.put("coveredByAdvances", coverage(inv, before));
        UUID order = inv.getSalesOrderId();
        outbox.write(order != null ? "SalesOrder" : "Invoice", order != null ? order : inv.getId(), TOPIC,
                STATUS_CHANGED, 1, inv.getIssuerCompanyId(), p);
    }

    /** An advance or a correction of one: what changes the order's advance coverage. */
    static boolean movesAdvances(Invoice inv) {
        return inv.getKind() == InvoiceKind.ADVANCE || "KOR_ZAL".equals(inv.getFaKind());
    }

    private Boolean coverage(Invoice inv, KsefStatus before) {
        boolean crossesRejected = (before == KsefStatus.REJECTED) != (inv.getKsefStatus() == KsefStatus.REJECTED);
        if (!movesAdvances(inv) || !crossesRejected || inv.getSalesOrderId() == null) {
            return null;
        }
        KsefCoverage c = coverage.getIfAvailable();
        return c == null ? null : c.coverageAfter(inv);
    }
}
