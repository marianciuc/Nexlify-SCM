package com.marianciuc.nexifly.billing.direct;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.money.Money;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Events of direct invoices on {@code billing-events} (WS-3, {@code docs/contracts/events/billing-commands.md}),
 * written through the outbox inside the transaction of the invoice change. Aggregate {@code SalesOrder}, key =
 * {@code salesOrderId} (per-order ordering for inventory), tenant = the issuing company, version 1. {@code InvoiceIssued}
 * is never sent for a direct invoice; the payloads carry no {@code orderId}, {@code buyerCompanyId} or
 * {@code sellerCompanyId}, so no marketplace consumer can mistake them for an order.
 */
@Component
@RequiredArgsConstructor
public class DirectInvoiceEvents {

    static final String TOPIC = "billing-events";
    static final String AGGREGATE = "SalesOrder";
    public static final String ISSUED = "DirectInvoiceIssued";
    public static final String CANCELLED = "DirectInvoiceCancelled";

    /** A signed change of the invoiced base-unit quantity of one sales-order line. */
    public record LineDelta(UUID orderLineId, int baseQuantity) {
    }

    private final OutboxWriter outbox;
    private final Clock clock;

    /** {@code lines} are sent as given: positive for a DIRECT invoice, signed for a correction, empty otherwise. */
    public void issued(Invoice inv, List<LineDelta> lines, boolean coveredByAdvances) {
        Map<String, Object> p = common(inv, lines, coveredByAdvances);
        p.put("faKind", inv.getFaKind());
        p.put("issuedAt", inv.getIssuedAt());
        write(ISSUED, inv, p);
    }

    /** {@code lines} are sent as given: the caller passes the negated deltas of the cancelled invoice ({@link #negated}). */
    public void cancelled(Invoice inv, List<LineDelta> lines, boolean coveredByAdvances) {
        Map<String, Object> p = common(inv, lines, coveredByAdvances);
        p.put("faKind", inv.getFaKind());
        p.put("cancelledAt", clock.instant());
        write(CANCELLED, inv, p);
    }

    /**
     * What a DIRECT invoice moves on its order lines (its base quantities); nothing for the other kinds. A correction's
     * rows hold the line's state after it, so its deltas (after − before) come from {@code DirectCorrectionService}.
     */
    public static List<LineDelta> deltasOf(Invoice inv) {
        List<LineDelta> out = new ArrayList<>();
        if (inv.getKind() != InvoiceKind.DIRECT) {
            return out;
        }
        for (InvoiceLine l : inv.getLines()) {
            if (l.getSalesOrderLineId() != null && l.getBaseQuantity() != null) {
                out.add(new LineDelta(l.getSalesOrderLineId(), l.getBaseQuantity()));
            }
        }
        return out;
    }

    public static List<LineDelta> negated(List<LineDelta> lines) {
        return lines.stream().map(d -> new LineDelta(d.orderLineId(), -d.baseQuantity())).toList();
    }

    private static Map<String, Object> common(Invoice inv, List<LineDelta> lines, boolean coveredByAdvances) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("invoiceId", inv.getId());
        p.put("invoiceNumber", inv.getNumber());
        p.put("kind", inv.getKind().name());
        p.put("companyId", inv.getIssuerCompanyId());
        p.put("salesOrderId", inv.getSalesOrderId());
        p.put("salesOrderNumber", inv.getSalesOrderNumber());
        p.put("counterpartyId", inv.getBuyerCounterpartyId());
        p.put("gross", new Money(Amounts.scale(inv.getGross()), Money.PLN));
        p.put("coveredByAdvances", coveredByAdvances);
        List<Map<String, Object>> out = new ArrayList<>(lines.size());
        for (LineDelta d : lines) {
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("orderLineId", d.orderLineId());
            l.put("baseQuantity", d.baseQuantity());
            out.add(l);
        }
        p.put("lines", out);
        return p;
    }

    private void write(String eventType, Invoice inv, Map<String, Object> payload) {
        outbox.write(AGGREGATE, inv.getSalesOrderId(), TOPIC, eventType, 1, inv.getIssuerCompanyId(), payload);
    }
}
