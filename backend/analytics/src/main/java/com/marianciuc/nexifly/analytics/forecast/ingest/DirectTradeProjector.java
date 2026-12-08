package com.marianciuc.nexifly.analytics.forecast.ingest;

import static com.marianciuc.nexifly.analytics.projection.Json.bool;
import static com.marianciuc.nexifly.analytics.projection.Json.date;
import static com.marianciuc.nexifly.analytics.projection.Json.decimal;
import static com.marianciuc.nexifly.analytics.projection.Json.field;
import static com.marianciuc.nexifly.analytics.projection.Json.instant;
import static com.marianciuc.nexifly.analytics.projection.Json.integer;
import static com.marianciuc.nexifly.analytics.projection.Json.text;
import static com.marianciuc.nexifly.analytics.projection.Json.uuid;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

/**
 * Stores the lines of {@code DirectSaleIssued} (WZ) and {@code DirectPurchaseReceived} (PZ) keyed by
 * {@code (document_id, product_id)}. A reversal sets {@code reversed_at} on the original line, it never adds a negative
 * line; one arriving before its original creates a placeholder that the original later fills without clearing
 * {@code reversed_at}. Runs inside the {@code IdempotentConsumer} transaction.
 */
@Component
public class DirectTradeProjector {

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public DirectTradeProjector(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** @return true when at least one line was written */
    public boolean apply(JsonNode envelope) {
        String type = text(envelope, "eventType", "type");
        boolean sale = DemandEventListener.SALE.equals(type);
        if (!sale && !DemandEventListener.PURCHASE.equals(type)) {
            return false;
        }
        JsonNode p = field(envelope, "payload");
        p = p == null ? envelope : p;
        UUID documentId = uuid(p, "documentId");
        JsonNode lines = field(p, "lines");
        if (documentId == null || lines == null || !lines.isArray()) {
            return false;
        }
        Instant postedAt = instant(p, "postedAt");
        postedAt = postedAt == null ? instant(envelope, "occurredAt") : postedAt;
        postedAt = postedAt == null ? clock.instant() : postedAt;
        boolean reversal = Boolean.TRUE.equals(bool(p, "reversal"));
        UUID eventId = uuid(envelope, "eventId");
        // one stock document can carry several lines of one product (FEFO batch picks, two lots, two order
        // lines): the key is (document, product), so they are summed here instead of overwriting each other
        Map<UUID, Lot> byProduct = new LinkedHashMap<>();
        for (JsonNode line : lines) {
            UUID productId = uuid(line, "productId");
            if (productId != null) {
                byProduct.merge(productId, Lot.of(line, sale), Lot::plus);
            }
        }
        int written = 0;
        for (Map.Entry<UUID, Lot> entry : byProduct.entrySet()) {
            UUID productId = entry.getKey();
            Lot line = entry.getValue();
            MapSqlParameterSource params = new MapSqlParameterSource()
                    .addValue("doc", documentId).addValue("product", productId)
                    .addValue("at", Timestamp.from(postedAt)).addValue("event", eventId);
            if (reversal) {
                reverse(sale, params);
            } else if (sale) {
                upsertSale(p, line, postedAt, params);
            } else {
                upsertPurchase(p, line, postedAt, params);
            }
            written++;
        }
        return written > 0;
    }

    private void reverse(boolean sale, MapSqlParameterSource params) {
        jdbc.update("INSERT INTO " + (sale ? "direct_sale_lines" : "direct_purchase_lines") + """
                 (document_id, product_id, reversed_at, event_id) VALUES (:doc, :product, :at, :event)
                ON CONFLICT (document_id, product_id) DO UPDATE SET reversed_at = EXCLUDED.reversed_at
                """, params);
    }

    private void upsertSale(JsonNode p, Lot line, Instant postedAt, MapSqlParameterSource params) {
        jdbc.update("""
                INSERT INTO direct_sale_lines (document_id, product_id, company_id, counterparty_id, counterparty_name,
                    warehouse_id, document_number, sales_order_id, sales_order_number, posted_at, quantity,
                    revenue_net, cost_net, event_id)
                VALUES (:doc, :product, :company, :cp, :cpName, :wh, :number, :order, :orderNumber, :at, :qty,
                    :revenue, :cost, :event)
                ON CONFLICT (document_id, product_id) DO UPDATE SET
                    company_id = EXCLUDED.company_id, counterparty_id = EXCLUDED.counterparty_id,
                    counterparty_name = EXCLUDED.counterparty_name, warehouse_id = EXCLUDED.warehouse_id,
                    document_number = EXCLUDED.document_number, sales_order_id = EXCLUDED.sales_order_id,
                    sales_order_number = EXCLUDED.sales_order_number, posted_at = EXCLUDED.posted_at,
                    quantity = EXCLUDED.quantity, revenue_net = EXCLUDED.revenue_net, cost_net = EXCLUDED.cost_net,
                    event_id = EXCLUDED.event_id
                """, params
                .addValue("company", uuid(p, "companyId")).addValue("cp", uuid(p, "counterpartyId"))
                .addValue("cpName", text(p, "counterpartyName")).addValue("wh", uuid(p, "warehouseId"))
                .addValue("number", text(p, "documentNumber")).addValue("order", uuid(p, "salesOrderId"))
                .addValue("orderNumber", text(p, "salesOrderNumber"))
                .addValue("qty", line.quantity()).addValue("revenue", line.amount())
                .addValue("cost", line.cost()));
    }

    private void upsertPurchase(JsonNode p, Lot line, Instant postedAt, MapSqlParameterSource params) {
        Instant sentAt = instant(p, "purchaseOrderSentAt");
        jdbc.update("""
                INSERT INTO direct_purchase_lines (document_id, product_id, company_id, supplier_id, supplier_name,
                    warehouse_id, document_number, purchase_order_id, purchase_order_number, order_date, sent_at,
                    expected_date, posted_at, quantity, amount_net, event_id)
                VALUES (:doc, :product, :company, :supplier, :supplierName, :wh, :number, :order, :orderNumber,
                    :orderDate, :sentAt, :expected, :at, :qty, :amount, :event)
                ON CONFLICT (document_id, product_id) DO UPDATE SET
                    company_id = EXCLUDED.company_id, supplier_id = EXCLUDED.supplier_id,
                    supplier_name = EXCLUDED.supplier_name, warehouse_id = EXCLUDED.warehouse_id,
                    document_number = EXCLUDED.document_number, purchase_order_id = EXCLUDED.purchase_order_id,
                    purchase_order_number = EXCLUDED.purchase_order_number, order_date = EXCLUDED.order_date,
                    sent_at = EXCLUDED.sent_at, expected_date = EXCLUDED.expected_date,
                    posted_at = EXCLUDED.posted_at, quantity = EXCLUDED.quantity, amount_net = EXCLUDED.amount_net,
                    event_id = EXCLUDED.event_id
                """, params
                .addValue("company", uuid(p, "companyId")).addValue("supplier", uuid(p, "counterpartyId"))
                .addValue("supplierName", text(p, "counterpartyName")).addValue("wh", uuid(p, "warehouseId"))
                .addValue("number", text(p, "documentNumber")).addValue("order", uuid(p, "purchaseOrderId"))
                .addValue("orderNumber", text(p, "purchaseOrderNumber"))
                .addValue("orderDate", date(p, "purchaseOrderDate"))
                .addValue("sentAt", sentAt == null ? null : Timestamp.from(sentAt))
                .addValue("expected", date(p, "expectedDate"))
                .addValue("qty", line.quantity()).addValue("amount", line.amount()));
    }

    /** Summed lines of one product in one document; {@code cost} is null when any line has no cost. */
    private record Lot(Integer quantity, BigDecimal amount, BigDecimal cost) {

        static Lot of(JsonNode line, boolean sale) {
            return new Lot(integer(line, "quantity"), decimal(line, sale ? "revenueNet" : "amountNet"),
                    sale ? decimal(line, "costNet") : null);
        }

        Lot plus(Lot o) {
            return new Lot(sum(quantity, o.quantity), sum(amount, o.amount), cost == null || o.cost == null ? null
                    : cost.add(o.cost));
        }

        private static Integer sum(Integer a, Integer b) {
            return a == null ? b : b == null ? a : a + b;
        }

        private static BigDecimal sum(BigDecimal a, BigDecimal b) {
            return a == null ? b : b == null ? a : a.add(b);
        }
    }
}
