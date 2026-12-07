package com.marianciuc.nexifly.inventory.trade.sales;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.inventory.common.JsonText;

import tools.jackson.databind.JsonNode;

/**
 * Keeps {@code sales_order_lines.invoiced_base}, {@code sales_orders.advance_covered} and the order's invoicing status
 * in step with the direct invoices of billing ({@code DirectInvoiceIssued}, {@code DirectInvoiceCancelled} on
 * {@code billing-events}, WS-3). The line deltas are signed (a cancellation and a quantity correction send negative
 * ones), so the listener only adds. A pro forma invoices nothing; {@code coveredByAdvances} counts on ADVANCE events and on
 * corrections of an advance ({@code kind = DIRECT_CORRECTION}, {@code faKind = KOR_ZAL}) only. Idempotent per eventId; every other event type of the
 * topic is ignored.
 *
 * <p>The order row is locked ({@code FOR UPDATE}) like in every order command; events of one order arrive in order
 * (key = salesOrderId).
 */
@Component
public class InvoiceEventsListener {

    static final String GROUP = "inventory-trade-invoicing";
    private static final Logger log = LoggerFactory.getLogger(InvoiceEventsListener.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Envelope(UUID eventId, String eventType, JsonNode payload) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payload(UUID invoiceId, String kind, String faKind, UUID companyId, UUID salesOrderId,
                   boolean coveredByAdvances, List<Delta> lines) {

        /** An advance or a correction of one (KOR_ZAL): the only events whose {@code coveredByAdvances} counts. */
        boolean carriesCoverage() {
            return "ADVANCE".equals(kind) || ("DIRECT_CORRECTION".equals(kind) && "KOR_ZAL".equals(faKind));
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Delta(UUID orderLineId, int baseQuantity) {
    }

    private final IdempotentConsumer idempotent;
    private final SalesOrderRepository orders;
    private final SalesOrderLineRepository lineRepository;

    public InvoiceEventsListener(IdempotentConsumer idempotent, SalesOrderRepository orders,
                                 SalesOrderLineRepository lineRepository) {
        this.idempotent = idempotent;
        this.orders = orders;
        this.lineRepository = lineRepository;
    }

    @KafkaListener(topics = "billing-events", groupId = GROUP)
    public void onMessage(String message) {
        Envelope env;
        Payload p;
        try {
            env = JsonText.mapper().readValue(message, Envelope.class);
            if (env.eventId() == null || env.eventType() == null || env.payload() == null) {
                return;
            }
            if (!"DirectInvoiceIssued".equals(env.eventType()) && !"DirectInvoiceCancelled".equals(env.eventType())) {
                log.debug("Ignoring {} on billing-events", env.eventType());
                return;
            }
            p = JsonText.mapper().treeToValue(env.payload(), Payload.class);
        } catch (RuntimeException e) {
            log.warn("Skipping unparseable billing event: {}", e.getMessage());
            return;
        }
        if (p.salesOrderId() == null || p.companyId() == null) {
            log.warn("Skipping {} {} without salesOrderId/companyId", env.eventType(), env.eventId());
            return;
        }
        if ("PROFORMA".equals(p.kind())) {
            return; // a pro forma invoices nothing
        }
        idempotent.runOnce(env.eventId(), GROUP, () -> apply(env.eventType(), p));
    }

    void apply(String type, Payload p) {
        Optional<SalesOrder> found = orders.lockByIdAndCompanyId(p.salesOrderId(), p.companyId());
        if (found.isEmpty()) {
            log.warn("{} for sales order {} that company {} does not own: skipped", type, p.salesOrderId(),
                    p.companyId());
            return;
        }
        SalesOrder order = found.get();
        List<SalesOrderLine> lines = lineRepository.findByOrderIdOrderByLineNo(order.getId());
        Map<UUID, SalesOrderLine> byId = new HashMap<>();
        lines.forEach(l -> byId.put(l.getId(), l));
        for (Delta d : p.lines() == null ? List.<Delta>of() : p.lines()) {
            SalesOrderLine line = d.orderLineId() == null ? null : byId.get(d.orderLineId());
            if (line == null) {
                log.warn("{} names order line {} that sales order {} does not have: skipped", type, d.orderLineId(),
                        order.getId());
                continue;
            }
            line.setInvoicedBase(line.getInvoicedBase() + d.baseQuantity());
            if (line.getInvoicedBase() < 0) {
                log.warn("{} of invoice {} leaves order line {} of sales order {} at {} invoiced (negative)", type,
                        p.invoiceId(), line.getId(), order.getId(), line.getInvoicedBase());
            }
        }
        if (p.carriesCoverage()) {
            order.setAdvanceCovered(p.coveredByAdvances()); // authoritative on ADVANCE and KOR_ZAL events only
        }
        SalesOrderInvoicing.recompute(order, lines);
        lineRepository.saveAll(lines);
        orders.save(order);
        log.info("{} applied to sales order {}: {}", type, order.getId(), order.getInvoiceStatus());
    }
}
