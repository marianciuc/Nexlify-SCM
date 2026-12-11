package com.marianciuc.nexifly.analytics.projection;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static com.marianciuc.nexifly.analytics.projection.Json.bool;
import static com.marianciuc.nexifly.analytics.projection.Json.date;
import static com.marianciuc.nexifly.analytics.projection.Json.decimal;
import static com.marianciuc.nexifly.analytics.projection.Json.field;
import static com.marianciuc.nexifly.analytics.projection.Json.instant;
import static com.marianciuc.nexifly.analytics.projection.Json.integer;
import static com.marianciuc.nexifly.analytics.projection.Json.text;
import static com.marianciuc.nexifly.analytics.projection.Json.uuid;

/**
 * Projection updaters (note 13 §2). Each method is an UPSERT by business key that only fills gaps or moves a
 * field forward, so events may arrive out of order or be replayed after a projection reset. Must run inside the
 * {@code IdempotentConsumer} transaction; exactly-once is guaranteed by {@code processed_events}.
 */
@Slf4j
@Component
public class ProjectionHandler {

    private static final Set<String> SHIPPED = Set.of("SHIPPED", "IN_TRANSIT", "PICKED_UP", "OUT_FOR_DELIVERY");
    private static final Set<String> DELIVERED = Set.of("DELIVERED");
    private static final Set<String> CANCELLED = Set.of("CANCELLED", "REJECTED");
    private static final Set<String> UPHELD_DISPUTE = Set.of("CREDIT", "REFUND", "PARTIAL_REFUND", "ACCEPTED",
            "UPHELD", "RESOLVED_FOR_BUYER", "BUYER");

    /** Shipment-level events of {@code logistics-events} (all carry {@code kind}). */
    private static final Set<String> SHIPMENT_EVENTS = Set.of("ShipmentPlanned", "ShipmentPickedUp", "ShipmentDelivered",
            "ShipmentDeliveryFailed", "ShipmentCancelled", "SealMismatchDetected", "DeliveryRiskChanged");

    private final NamedParameterJdbcTemplate jdbc;
    private final UUID platformCompanyId;

    @Autowired
    public ProjectionHandler(NamedParameterJdbcTemplate jdbc,
                             @Value("${nexlify.analytics.platform-company-id:00000000-0000-0000-0000-000000000001}")
                             UUID platformCompanyId) {
        this.jdbc = jdbc;
        this.platformCompanyId = platformCompanyId;
    }

    public ProjectionHandler(NamedParameterJdbcTemplate jdbc) {
        this(jdbc, UUID.fromString("00000000-0000-0000-0000-000000000001"));
    }

    /**
     * Applies one envelope. Unknown event types are ignored (forward compatibility).
     *
     * @return true when the event type is projected
     */
    public boolean apply(String topic, JsonNode envelope) {
        String type = text(envelope, "eventType", "type");
        if (type == null) {
            return false;
        }
        JsonNode payload = field(envelope, "payload");
        if (payload == null) {
            payload = envelope;
        }
        Instant occurredAt = instant(envelope, "occurredAt", "timestamp");
        if (occurredAt == null) {
            occurredAt = Instant.now();
        }
        UUID eventId = uuid(envelope, "eventId", "id");
        UUID tenantId = uuid(envelope, "tenantId");
        Event e = new Event(type, payload, occurredAt, eventId == null ? UUID.randomUUID() : eventId, tenantId);
        if (SHIPMENT_EVENTS.contains(type) && "DIRECT".equals(text(payload, "kind"))) {
            return false; // a partner's direct sale is not a marketplace shipment (WS-6 §5.10): no fact row
        }
        return switch (type) {
            // order-events
            case "OrderSubmitted", "OrderPlaced", "OrderCreated" -> orderSubmitted(e);
            case "OrderStatusChanged" -> orderStatusChanged(e);
            case "OrderCancelled" -> orderCancelled(e);
            case "OrderDisputed" -> orderDisputed(e);
            case "OrderDisputeResolved", "DisputeResolved" -> disputeResolved(e);
            case "OrderCompleted" -> orderCompleted(e);
            // billing-events
            case "InvoiceIssued" -> invoiceIssued(e);
            case "PaymentReceived" -> paymentReceived(e);
            case "OrderPaymentCompleted" -> orderPaymentCompleted(e);
            case "InvoiceOverdue" -> invoiceOverdue(e);
            case "InvoiceCancelled" -> invoiceCancelled(e);
            case "CommissionAccrued" -> commissionAccrued(e);
            // inventory-events
            case "StockConsumed", "CostAdjusted", "StockReceived", "StockLevelLow", "StockReservationFailed",
                 "StockAdjusted" -> stockEvent(e);
            // logistics-events
            case "ShipmentsCreated" -> shipmentsCreated(e);
            case "ShipmentPlanned" -> shipmentPlanned(e);
            case "ShipmentPickedUp" -> shipmentPickedUp(e);
            case "ShipmentDelivered" -> shipmentDelivered(e);
            case "ShipmentDeliveryFailed" -> shipmentDeliveryFailed(e);
            case "PlanningRunCompleted" -> planningRunCompleted(e);
            case "TripCompleted" -> tripCompleted(e);
            // rfq-events
            case "RfqPublished" -> rfqPublished(e);
            case "BidSubmitted" -> bidSubmitted(e);
            case "RfqAwarded" -> rfqAwarded(e);
            case "RfqClosed" -> rfqClosed(e);
            case "RfqCancelled" -> rfqCancelled(e);
            // user-events (company dimension)
            case "CompanyRegistered", "CompanyVerified", "CompanyBlocked", "CompanyUpdated",
                 "CompanyVerificationChecked" -> company(e);
            default -> false;
        };
    }

    /** Carrier of a run: the payload field, absent (event of an older logistic) = platform. */
    private UUID carrierOf(Event e) {
        UUID carrier = uuid(e.p, "carrierCompanyId");
        return carrier == null ? platformCompanyId : carrier;
    }

    record Event(String type, JsonNode p, Instant at, UUID eventId, UUID tenantId) {
    }

    // ------------------------------------------------------------------------------------------- orders

    private boolean orderSubmitted(Event e) {
        UUID orderId = uuid(e.p, "orderId", "id");
        if (orderId == null) {
            return false;
        }
        ensureOrder(orderId, uuid(e.p, "buyerCompanyId"), uuid(e.p, "sellerCompanyId"));
        JsonNode lines = field(e.p, "lines", "items");
        BigDecimal linesTotal = BigDecimal.ZERO;
        if (lines != null && lines.isArray()) {
            int index = 0;
            for (JsonNode line : lines) {
                linesTotal = linesTotal.add(upsertLine(orderId, line, index++));
            }
        }
        BigDecimal goods = decimal(e.p, "goodsNet", "totalNet", "netTotal");
        if (goods == null && linesTotal.signum() > 0) {
            goods = linesTotal;
        }
        Instant submittedAt = instant(e.p, "submittedAt", "createdAt", "placedAt");
        jdbc.update("""
                UPDATE order_facts SET
                    order_number = COALESCE(CAST(:number AS varchar), order_number),
                    source = COALESCE(CAST(:source AS varchar), source),
                    goods_net = COALESCE(CAST(:goods AS numeric), goods_net),
                    delivery_price_net = COALESCE(CAST(:delivery AS numeric), delivery_price_net),
                    commission_net = COALESCE(CAST(:commission AS numeric), commission_net),
                    solo_cost_net = COALESCE(solo_cost_net, CAST(:solo AS numeric)),
                    submitted_at = COALESCE(submitted_at, CAST(:submitted AS timestamptz)),
                    updated_at = NOW()
                WHERE order_id = :id
                """, params()
                .addValue("id", orderId)
                .addValue("number", text(e.p, "orderNumber", "number"))
                .addValue("source", text(e.p, "source"))
                .addValue("goods", goods)
                .addValue("delivery", decimal(e.p, "deliveryPriceNet", "deliveryNet"))
                .addValue("commission", decimal(e.p, "commissionNet"))
                .addValue("solo", decimal(e.p, "soloCostNet"))
                .addValue("submitted", ts(submittedAt != null ? submittedAt : e.at)));
        moveStatus(orderId, "SUBMITTED", e.at);
        return true;
    }

    private BigDecimal upsertLine(UUID orderId, JsonNode line, int index) {
        String key = text(line, "lineId", "id", "offerId", "productId", "sku");
        if (key == null) {
            key = "line-" + index;
        }
        BigDecimal qty = decimal(line, "qty", "quantity");
        BigDecimal unitPrice = decimal(line, "unitPriceNet", "unitPrice", "priceNet");
        BigDecimal lineNet = decimal(line, "lineNet", "lineTotalNet", "netTotal", "totalNet");
        if (lineNet == null && qty != null && unitPrice != null) {
            lineNet = qty.multiply(unitPrice).setScale(2, java.math.RoundingMode.HALF_UP);
        }
        String categoryLabel = text(line, "categoryName", "categoryLabel", "category");
        String categoryKey = text(line, "categoryKey", "categoryId", "categorySlug");
        if (categoryKey == null && categoryLabel != null) {
            categoryKey = categoryLabel.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        }
        jdbc.update("""
                INSERT INTO order_line_facts (order_id, line_key, offer_id, product_id, sku, product_name, category_key,
                                              category_label, quantity, unit, unit_price_net, line_net)
                VALUES (:order, :key, :offer, :product, :sku, :name, :ckey, :clabel, :qty, :unit, :price, :net)
                ON CONFLICT (order_id, line_key) DO UPDATE SET
                    offer_id = EXCLUDED.offer_id, product_id = EXCLUDED.product_id, sku = EXCLUDED.sku,
                    product_name = EXCLUDED.product_name, category_key = EXCLUDED.category_key,
                    category_label = EXCLUDED.category_label, quantity = EXCLUDED.quantity, unit = EXCLUDED.unit,
                    unit_price_net = EXCLUDED.unit_price_net, line_net = EXCLUDED.line_net
                """, params()
                .addValue("order", orderId)
                .addValue("key", key)
                .addValue("offer", text(line, "offerId"))
                .addValue("product", text(line, "productId"))
                .addValue("sku", text(line, "sku"))
                .addValue("name", text(line, "productName", "name"))
                .addValue("ckey", categoryKey)
                .addValue("clabel", categoryLabel)
                .addValue("qty", qty == null ? BigDecimal.ZERO : qty)
                .addValue("unit", text(line, "unit", "uom"))
                .addValue("price", unitPrice)
                .addValue("net", lineNet == null ? BigDecimal.ZERO : lineNet));
        return lineNet == null ? BigDecimal.ZERO : lineNet;
    }

    private boolean orderStatusChanged(Event e) {
        UUID orderId = uuid(e.p, "orderId");
        String to = text(e.p, "to", "status", "newStatus");
        if (orderId == null || to == null) {
            return false;
        }
        ensureOrder(orderId, uuid(e.p, "buyerCompanyId"), uuid(e.p, "sellerCompanyId"));
        to = to.toUpperCase(Locale.ROOT);
        Instant at = instant(e.p, "changedAt", "at");
        at = at == null ? e.at : at;
        String column = null;
        if ("PAID".equals(to)) {
            column = "paid_at";
        } else if (SHIPPED.contains(to)) {
            column = "shipped_at";
        } else if (DELIVERED.contains(to)) {
            column = "delivered_at";
        } else if ("COMPLETED".equals(to)) {
            column = "completed_at";
        } else if (CANCELLED.contains(to)) {
            column = "cancelled_at";
        }
        if (column != null) {
            setTimestampIfNull(orderId, column, at);
        }
        if (CANCELLED.contains(to)) {
            jdbc.update("UPDATE order_facts SET cancel_reason = COALESCE(cancel_reason, CAST(:r AS varchar)) WHERE order_id = :id",
                    params().addValue("id", orderId).addValue("r", text(e.p, "reason")));
        }
        moveStatus(orderId, to, at);
        return true;
    }

    private boolean orderCancelled(Event e) {
        UUID orderId = uuid(e.p, "orderId");
        if (orderId == null) {
            return false;
        }
        ensureOrder(orderId, uuid(e.p, "buyerCompanyId"), uuid(e.p, "sellerCompanyId"));
        Instant at = instant(e.p, "cancelledAt");
        at = at == null ? e.at : at;
        setTimestampIfNull(orderId, "cancelled_at", at);
        jdbc.update("UPDATE order_facts SET cancel_reason = COALESCE(CAST(:r AS varchar), cancel_reason) WHERE order_id = :id",
                params().addValue("id", orderId).addValue("r", text(e.p, "reason")));
        moveStatus(orderId, "CANCELLED", at);
        return true;
    }

    private boolean orderDisputed(Event e) {
        UUID orderId = uuid(e.p, "orderId");
        if (orderId == null) {
            return false;
        }
        ensureOrder(orderId, uuid(e.p, "buyerCompanyId"), uuid(e.p, "sellerCompanyId"));
        jdbc.update("UPDATE order_facts SET disputed = TRUE WHERE order_id = :id", params().addValue("id", orderId));
        return true;
    }

    private boolean disputeResolved(Event e) {
        UUID orderId = uuid(e.p, "orderId");
        if (orderId == null) {
            return false;
        }
        ensureOrder(orderId, null, null);
        String outcome = text(e.p, "resolution", "outcome", "decision");
        boolean upheld = outcome != null && UPHELD_DISPUTE.contains(outcome.toUpperCase(Locale.ROOT));
        jdbc.update("UPDATE order_facts SET disputed = TRUE, dispute_upheld = :u WHERE order_id = :id",
                params().addValue("id", orderId).addValue("u", upheld));
        return true;
    }

    private boolean orderCompleted(Event e) {
        UUID orderId = uuid(e.p, "orderId");
        if (orderId == null) {
            return false;
        }
        ensureOrder(orderId, uuid(e.p, "buyerCompanyId"), uuid(e.p, "sellerCompanyId"));
        Instant at = instant(e.p, "completedAt");
        at = at == null ? e.at : at;
        jdbc.update("""
                UPDATE order_facts SET
                    completed_at = COALESCE(completed_at, CAST(:at AS timestamptz)),
                    delivered_at = COALESCE(delivered_at, CAST(:at AS timestamptz)),
                    on_time = COALESCE(CAST(:onTime AS boolean), on_time),
                    in_full = COALESCE(CAST(:inFull AS boolean), in_full),
                    lead_time_hours = COALESCE(CAST(:lead AS numeric), lead_time_hours),
                    goods_net = COALESCE(goods_net, CAST(:goods AS numeric)),
                    commission_net = COALESCE(CAST(:commission AS numeric), commission_net),
                    updated_at = NOW()
                WHERE order_id = :id
                """, params()
                .addValue("id", orderId)
                .addValue("at", ts(at))
                .addValue("onTime", bool(e.p, "onTime"))
                .addValue("inFull", bool(e.p, "inFull"))
                .addValue("lead", decimal(e.p, "leadTimeHours"))
                .addValue("goods", decimal(e.p, "goodsNet"))
                .addValue("commission", decimal(e.p, "commissionNet")));
        moveStatus(orderId, "COMPLETED", at);
        return true;
    }

    private void ensureOrder(UUID orderId, UUID buyer, UUID seller) {
        jdbc.update("""
                INSERT INTO order_facts (order_id, buyer_company_id, seller_company_id)
                VALUES (:id, CAST(:buyer AS uuid), CAST(:seller AS uuid))
                ON CONFLICT (order_id) DO UPDATE SET
                    buyer_company_id = COALESCE(order_facts.buyer_company_id, EXCLUDED.buyer_company_id),
                    seller_company_id = COALESCE(order_facts.seller_company_id, EXCLUDED.seller_company_id)
                """, params().addValue("id", orderId).addValue("buyer", buyer).addValue("seller", seller));
    }

    /** Status moves only forward in event time (a late {@code OrderSubmitted} does not undo COMPLETED). */
    private void moveStatus(UUID orderId, String status, Instant at) {
        jdbc.update("""
                UPDATE order_facts SET status = :status, status_at = CAST(:at AS timestamptz)
                WHERE order_id = :id AND (status_at IS NULL OR status_at <= CAST(:at AS timestamptz))
                """, params().addValue("id", orderId).addValue("status", status).addValue("at", ts(at)));
    }

    private void setTimestampIfNull(UUID orderId, String column, Instant at) {
        // column comes from a fixed whitelist above, never from input
        jdbc.update("UPDATE order_facts SET " + column + " = COALESCE(" + column + ", CAST(:at AS timestamptz)) WHERE order_id = :id",
                params().addValue("id", orderId).addValue("at", ts(at)));
    }

    // ------------------------------------------------------------------------------------------- billing

    private boolean invoiceIssued(Event e) {
        UUID invoiceId = uuid(e.p, "invoiceId", "id");
        if (invoiceId == null) {
            return false;
        }
        BigDecimal gross = decimal(e.p, "gross", "grossTotal", "amountGross");
        Instant issuedAt = instant(e.p, "issuedAt", "issueDate");
        jdbc.update("""
                INSERT INTO payment_facts (invoice_id, order_id, kind, issuer_company_id, buyer_company_id, gross, balance,
                                           issued_at, due_at)
                VALUES (:id, CAST(:order AS uuid), :kind, CAST(:issuer AS uuid), CAST(:buyer AS uuid), CAST(:gross AS numeric),
                        CAST(:gross AS numeric), CAST(:issued AS timestamptz), CAST(:due AS timestamptz))
                ON CONFLICT (invoice_id) DO UPDATE SET
                    order_id = COALESCE(payment_facts.order_id, EXCLUDED.order_id),
                    kind = COALESCE(EXCLUDED.kind, payment_facts.kind),
                    issuer_company_id = COALESCE(EXCLUDED.issuer_company_id, payment_facts.issuer_company_id),
                    buyer_company_id = COALESCE(EXCLUDED.buyer_company_id, payment_facts.buyer_company_id),
                    gross = COALESCE(EXCLUDED.gross, payment_facts.gross),
                    balance = COALESCE(payment_facts.balance, EXCLUDED.balance),
                    issued_at = COALESCE(payment_facts.issued_at, EXCLUDED.issued_at),
                    due_at = COALESCE(EXCLUDED.due_at, payment_facts.due_at)
                """, params()
                .addValue("id", invoiceId)
                .addValue("order", uuid(e.p, "orderId"))
                .addValue("kind", text(e.p, "kind"))
                .addValue("issuer", uuid(e.p, "issuerCompanyId", "sellerCompanyId"))
                .addValue("buyer", uuid(e.p, "buyerCompanyId"))
                .addValue("gross", gross)
                .addValue("issued", ts(issuedAt == null ? e.at : issuedAt))
                .addValue("due", ts(instant(e.p, "dueAt", "dueDate"))));
        return true;
    }

    private boolean paymentReceived(Event e) {
        UUID invoiceId = uuid(e.p, "invoiceId");
        if (invoiceId == null) {
            return false;
        }
        ensureInvoice(invoiceId, uuid(e.p, "orderId"));
        BigDecimal invoicePaid = decimal(e.p, "invoicePaid");
        BigDecimal amount = decimal(e.p, "amount");
        BigDecimal balance = decimal(e.p, "invoiceBalance", "balance");
        Instant at = instant(e.p, "paidAt", "receivedAt");
        jdbc.update("""
                UPDATE payment_facts SET
                    paid = COALESCE(CAST(:invoicePaid AS numeric), paid + COALESCE(CAST(:amount AS numeric), 0)),
                    balance = COALESCE(CAST(:balance AS numeric),
                                       GREATEST(0, COALESCE(gross, 0) - COALESCE(CAST(:invoicePaid AS numeric), paid + COALESCE(CAST(:amount AS numeric), 0)))),
                    paid_at = CASE WHEN COALESCE(CAST(:balance AS numeric), 1) <= 0 THEN COALESCE(paid_at, CAST(:at AS timestamptz)) ELSE paid_at END
                WHERE invoice_id = :id
                """, params()
                .addValue("id", invoiceId)
                .addValue("invoicePaid", invoicePaid)
                .addValue("amount", amount)
                .addValue("balance", balance)
                .addValue("at", ts(at == null ? e.at : at)));
        return true;
    }

    private boolean orderPaymentCompleted(Event e) {
        UUID orderId = uuid(e.p, "orderId");
        if (orderId == null) {
            return false;
        }
        ensureOrder(orderId, null, null);
        Instant at = instant(e.p, "completedAt");
        setTimestampIfNull(orderId, "paid_at", at == null ? e.at : at);
        return true;
    }

    private boolean invoiceOverdue(Event e) {
        UUID invoiceId = uuid(e.p, "invoiceId");
        if (invoiceId == null) {
            return false;
        }
        ensureInvoice(invoiceId, uuid(e.p, "orderId"));
        jdbc.update("UPDATE payment_facts SET overdue = TRUE, balance = COALESCE(CAST(:b AS numeric), balance) WHERE invoice_id = :id",
                params().addValue("id", invoiceId).addValue("b", decimal(e.p, "balance")));
        return true;
    }

    private boolean invoiceCancelled(Event e) {
        UUID invoiceId = uuid(e.p, "invoiceId");
        if (invoiceId == null) {
            return false;
        }
        ensureInvoice(invoiceId, uuid(e.p, "orderId"));
        jdbc.update("UPDATE payment_facts SET cancelled = TRUE, balance = 0 WHERE invoice_id = :id",
                params().addValue("id", invoiceId));
        return true;
    }

    private boolean commissionAccrued(Event e) {
        UUID orderId = uuid(e.p, "orderId");
        BigDecimal commission = decimal(e.p, "commissionNet", "amountNet", "amount");
        if (orderId == null || commission == null) {
            return false;
        }
        ensureOrder(orderId, null, uuid(e.p, "sellerCompanyId"));
        jdbc.update("UPDATE order_facts SET commission_net = :c WHERE order_id = :id",
                params().addValue("id", orderId).addValue("c", commission));
        return true;
    }

    private void ensureInvoice(UUID invoiceId, UUID orderId) {
        jdbc.update("""
                INSERT INTO payment_facts (invoice_id, order_id) VALUES (:id, CAST(:order AS uuid))
                ON CONFLICT (invoice_id) DO NOTHING
                """, params().addValue("id", invoiceId).addValue("order", orderId));
    }

    // ------------------------------------------------------------------------------------------- inventory

    private boolean stockEvent(Event e) {
        UUID orderId = uuid(e.p, "orderId");
        BigDecimal cogs = decimal(e.p, "cogsNet", "deltaNet", "costDeltaNet");
        BigDecimal qty = decimal(e.p, "qty", "quantity", "available");
        JsonNode movements = field(e.p, "movements", "lines");
        if (movements != null && movements.isArray()) {
            BigDecimal sumCogs = BigDecimal.ZERO;
            BigDecimal sumQty = BigDecimal.ZERO;
            boolean anyCogs = false;
            for (JsonNode m : movements) {
                BigDecimal mq = decimal(m, "qty", "quantity");
                BigDecimal mc = decimal(m, "cogsNet");
                if (mc == null) {
                    BigDecimal unitCost = decimal(m, "unitCostNet");
                    if (unitCost != null && mq != null) {
                        mc = unitCost.multiply(mq);
                    }
                }
                if (mc != null) {
                    sumCogs = sumCogs.add(mc);
                    anyCogs = true;
                }
                if (mq != null) {
                    sumQty = sumQty.add(mq);
                }
            }
            if (cogs == null && anyCogs) {
                cogs = sumCogs.setScale(2, java.math.RoundingMode.HALF_UP);
            }
            if (qty == null) {
                qty = sumQty;
            }
        }
        if (cogs == null && "StockConsumed".equals(e.type)) {
            BigDecimal unitCost = decimal(e.p, "unitCostNet");
            if (unitCost != null && qty != null) {
                cogs = unitCost.multiply(qty).setScale(2, java.math.RoundingMode.HALF_UP);
            }
        }
        UUID seller = uuid(e.p, "sellerCompanyId", "ownerCompanyId");
        jdbc.update("""
                INSERT INTO stock_facts (event_id, event_type, occurred_at, seller_company_id, order_id, product_id,
                                         warehouse_id, quantity, cogs_net)
                VALUES (:id, :type, CAST(:at AS timestamptz), CAST(:seller AS uuid), CAST(:order AS uuid), :product,
                        CAST(:warehouse AS uuid), CAST(:qty AS numeric), CAST(:cogs AS numeric))
                ON CONFLICT (event_id) DO NOTHING
                """, params()
                .addValue("id", e.eventId)
                .addValue("type", e.type)
                .addValue("at", ts(e.at))
                .addValue("seller", seller != null ? seller : e.tenantId)
                .addValue("order", orderId)
                .addValue("product", text(e.p, "offerId", "productId", "sku"))
                .addValue("warehouse", uuid(e.p, "warehouseId"))
                .addValue("qty", qty)
                .addValue("cogs", cogs));
        if (orderId != null && ("StockConsumed".equals(e.type) || "CostAdjusted".equals(e.type)) && cogs != null) {
            ensureOrder(orderId, null, null);
            jdbc.update("""
                    UPDATE order_facts SET cogs_net = (
                        SELECT SUM(cogs_net) FROM stock_facts
                        WHERE order_id = :id AND event_type IN ('StockConsumed', 'CostAdjusted'))
                    WHERE order_id = :id
                    """, params().addValue("id", orderId));
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------- logistics

    private boolean shipmentsCreated(Event e) {
        UUID orderId = uuid(e.p, "orderId");
        JsonNode shipments = field(e.p, "shipments");
        if (orderId == null || shipments == null || !shipments.isArray()) {
            return false;
        }
        for (JsonNode s : shipments) {
            UUID shipmentId = uuid(s, "shipmentId", "id");
            if (shipmentId != null) {
                ensureShipment(shipmentId, orderId);
            }
        }
        return true;
    }

    private boolean shipmentPlanned(Event e) {
        UUID shipmentId = uuid(e.p, "shipmentId");
        UUID orderId = uuid(e.p, "orderId");
        if (shipmentId == null) {
            return false;
        }
        ensureShipment(shipmentId, orderId);
        jdbc.update("""
                UPDATE shipment_facts SET
                    trip_id = COALESCE(CAST(:trip AS uuid), trip_id),
                    planning_run_id = COALESCE(CAST(:run AS varchar), planning_run_id),
                    delivery_eta = COALESCE(CAST(:eta AS timestamptz), delivery_eta),
                    allocated_cost_net = COALESCE(CAST(:alloc AS numeric), allocated_cost_net),
                    solo_cost_net = COALESCE(CAST(:solo AS numeric), solo_cost_net)
                WHERE shipment_id = :id
                """, params()
                .addValue("id", shipmentId)
                .addValue("trip", uuid(e.p, "tripId"))
                .addValue("run", text(e.p, "planningRunId"))
                .addValue("eta", ts(instant(e.p, "deliveryEta")))
                .addValue("alloc", decimal(e.p, "allocatedCostNet"))
                .addValue("solo", decimal(e.p, "soloCostNet")));
        rollUpShipmentCosts(shipmentId);
        return true;
    }

    private boolean shipmentPickedUp(Event e) {
        UUID shipmentId = uuid(e.p, "shipmentId");
        if (shipmentId == null) {
            return false;
        }
        UUID orderId = uuid(e.p, "orderId");
        ensureShipment(shipmentId, orderId);
        Instant at = instant(e.p, "pickedUpAt");
        at = at == null ? e.at : at;
        jdbc.update("UPDATE shipment_facts SET picked_up_at = COALESCE(picked_up_at, CAST(:at AS timestamptz)) WHERE shipment_id = :id",
                params().addValue("id", shipmentId).addValue("at", ts(at)));
        if (orderId != null) {
            ensureOrder(orderId, null, null);
            setTimestampIfNull(orderId, "shipped_at", at);
        }
        return true;
    }

    private boolean shipmentDelivered(Event e) {
        UUID shipmentId = uuid(e.p, "shipmentId");
        if (shipmentId == null) {
            return false;
        }
        UUID orderId = uuid(e.p, "orderId");
        ensureShipment(shipmentId, orderId);
        Instant at = instant(e.p, "deliveredAt");
        at = at == null ? e.at : at;
        jdbc.update("""
                UPDATE shipment_facts SET delivered_at = COALESCE(delivered_at, CAST(:at AS timestamptz)),
                    within_window = COALESCE(CAST(:ww AS boolean), within_window),
                    in_full = COALESCE(CAST(:inFull AS boolean), in_full)
                WHERE shipment_id = :id
                """, params().addValue("id", shipmentId).addValue("at", ts(at))
                .addValue("ww", bool(e.p, "withinWindow")).addValue("inFull", bool(e.p, "inFull")));
        if (orderId != null) {
            ensureOrder(orderId, null, null);
            // the order is delivered when its last shipment is: keep the latest delivery time
            jdbc.update("""
                    UPDATE order_facts SET delivered_at = GREATEST(COALESCE(delivered_at, CAST(:at AS timestamptz)), CAST(:at AS timestamptz))
                    WHERE order_id = :id
                    """, params().addValue("id", orderId).addValue("at", ts(at)));
        }
        return true;
    }

    private boolean shipmentDeliveryFailed(Event e) {
        UUID shipmentId = uuid(e.p, "shipmentId");
        if (shipmentId == null) {
            return false;
        }
        ensureShipment(shipmentId, uuid(e.p, "orderId"));
        boolean pickup = "PICKUP".equalsIgnoreCase(text(e.p, "stage"));
        jdbc.update("""
                UPDATE shipment_facts SET failures = failures + 1,
                    pickup_failures = pickup_failures + CASE WHEN :pickup THEN 1 ELSE 0 END
                WHERE shipment_id = :id
                """, params().addValue("id", shipmentId).addValue("pickup", pickup));
        return true;
    }

    private void ensureShipment(UUID shipmentId, UUID orderId) {
        jdbc.update("""
                INSERT INTO shipment_facts (shipment_id, order_id) VALUES (:id, CAST(:order AS uuid))
                ON CONFLICT (shipment_id) DO UPDATE SET order_id = COALESCE(shipment_facts.order_id, EXCLUDED.order_id)
                """, params().addValue("id", shipmentId).addValue("order", orderId));
    }

    private void rollUpShipmentCosts(UUID shipmentId) {
        jdbc.update("""
                UPDATE order_facts o SET
                    solo_cost_net = s.solo, allocated_cost_net = s.alloc
                FROM (SELECT order_id, SUM(solo_cost_net) AS solo, SUM(allocated_cost_net) AS alloc
                      FROM shipment_facts
                      WHERE order_id = (SELECT order_id FROM shipment_facts WHERE shipment_id = :id)
                      GROUP BY order_id) s
                WHERE o.order_id = s.order_id
                """, params().addValue("id", shipmentId));
    }

    private boolean planningRunCompleted(Event e) {
        // logistic's run id is numeric ("1188"), the demo seed uses UUIDs: kept as text (V3).
        String runId = text(e.p, "planningRunId", "runId");
        LocalDate deliveryDate = date(e.p, "deliveryDate");
        if (runId == null || deliveryDate == null) {
            return false;
        }
        JsonNode fill = field(e.p, "avgFill");
        JsonNode trips = field(e.p, "tripsDetail", "tripDetails");
        java.util.TreeSet<String> depots = new java.util.TreeSet<>();
        if (trips != null && trips.isArray()) {
            for (JsonNode t : trips) {
                String depot = text(t, "depotId", "depotCode");
                if (depot != null && !depot.isBlank()) {
                    depots.add(depot);
                }
            }
        }
        jdbc.update("""
                INSERT INTO planning_run_facts (planning_run_id, delivery_date, shipments, trips, unassigned, solo_cost_total,
                    plan_cost_total, savings, km_total, km_solo, co2_kg_total, co2_kg_solo, avg_fill_weight, avg_fill_floor,
                    avg_fill_volume, matrix_source, savings_pct, solve_millis, depot_ids, last_event_at,
                    carrier_company_id)
                VALUES (:id, :date, :shipments, :trips, :unassigned, :solo, :plan, :savings, :km, :kmSolo, :co2, :co2Solo,
                    :fw, :ff, :fv, :source, :pct, :solve, :depots, CAST(:at AS timestamptz), :carrier)
                ON CONFLICT (planning_run_id) DO UPDATE SET
                    delivery_date = EXCLUDED.delivery_date, shipments = EXCLUDED.shipments, trips = EXCLUDED.trips,
                    unassigned = EXCLUDED.unassigned, solo_cost_total = EXCLUDED.solo_cost_total,
                    plan_cost_total = EXCLUDED.plan_cost_total, savings = EXCLUDED.savings, km_total = EXCLUDED.km_total,
                    km_solo = EXCLUDED.km_solo, co2_kg_total = EXCLUDED.co2_kg_total, co2_kg_solo = EXCLUDED.co2_kg_solo,
                    avg_fill_weight = EXCLUDED.avg_fill_weight, avg_fill_floor = EXCLUDED.avg_fill_floor,
                    avg_fill_volume = EXCLUDED.avg_fill_volume, matrix_source = EXCLUDED.matrix_source,
                    savings_pct = EXCLUDED.savings_pct, solve_millis = EXCLUDED.solve_millis,
                    depot_ids = EXCLUDED.depot_ids, last_event_at = EXCLUDED.last_event_at,
                    carrier_company_id = EXCLUDED.carrier_company_id
                WHERE planning_run_facts.last_event_at IS NULL OR planning_run_facts.last_event_at <= EXCLUDED.last_event_at
                """, params()
                .addValue("id", runId)
                .addValue("carrier", carrierOf(e))
                .addValue("date", deliveryDate)
                .addValue("shipments", integer(e.p, "shipments"))
                .addValue("trips", integer(e.p, "trips"))
                .addValue("unassigned", integer(e.p, "unassigned"))
                .addValue("solo", decimal(e.p, "soloCostTotal"))
                .addValue("plan", decimal(e.p, "planCostTotal"))
                .addValue("savings", decimal(e.p, "savings"))
                .addValue("km", decimal(e.p, "kmTotal"))
                .addValue("kmSolo", decimal(e.p, "kmSolo"))
                .addValue("co2", decimal(e.p, "co2KgTotal"))
                .addValue("co2Solo", decimal(e.p, "co2KgSolo"))
                .addValue("fw", decimal(fill, "weight"))
                .addValue("ff", decimal(fill, "floor", "ldm"))
                .addValue("fv", decimal(fill, "volume"))
                .addValue("source", text(e.p, "matrixSource"))
                .addValue("pct", decimal(e.p, "savingsPct"))
                .addValue("solve", decimal(e.p, "solveMillis") == null ? null : decimal(e.p, "solveMillis").longValue())
                .addValue("depots", depots.isEmpty() ? null : String.join("+", depots))
                .addValue("at", ts(e.at)));
        if (trips != null && trips.isArray()) {
            for (JsonNode t : trips) {
                UUID tripId = uuid(t, "tripId", "id");
                if (tripId == null) {
                    continue;
                }
                JsonNode peak = field(t, "peakFill");
                jdbc.update("""
                        INSERT INTO trip_facts (trip_id, planning_run_id, vehicle_type, planned_km, planned_cost,
                            peak_fill_weight, peak_fill_floor, peak_fill_volume, co2_kg, trip_number, depot_id, shipments,
                            sellers, empty_km)
                        VALUES (:id, :run, :vt, :km, :cost, :fw, :ff, :fv, :co2, :number, :depot, :shipments, :sellers,
                            :emptyKm)
                        ON CONFLICT (trip_id) DO UPDATE SET planning_run_id = EXCLUDED.planning_run_id,
                            trip_number = EXCLUDED.trip_number, depot_id = EXCLUDED.depot_id,
                            shipments = EXCLUDED.shipments, sellers = EXCLUDED.sellers, empty_km = EXCLUDED.empty_km,
                            vehicle_type = EXCLUDED.vehicle_type, planned_km = EXCLUDED.planned_km,
                            planned_cost = EXCLUDED.planned_cost, peak_fill_weight = EXCLUDED.peak_fill_weight,
                            peak_fill_floor = EXCLUDED.peak_fill_floor, peak_fill_volume = EXCLUDED.peak_fill_volume,
                            co2_kg = EXCLUDED.co2_kg
                        """, params()
                        .addValue("id", tripId)
                        .addValue("run", runId)
                        .addValue("vt", text(t, "vehicleType"))
                        .addValue("km", decimal(t, "plannedKm"))
                        .addValue("cost", decimal(t, "plannedCost"))
                        .addValue("fw", decimal(peak, "weight"))
                        .addValue("ff", decimal(peak, "floor"))
                        .addValue("fv", decimal(peak, "volume"))
                        .addValue("co2", decimal(t, "co2Kg"))
                        .addValue("number", text(t, "tripNumber"))
                        .addValue("depot", text(t, "depotId", "depotCode"))
                        .addValue("shipments", integer(t, "shipments"))
                        .addValue("sellers", integer(t, "sellers"))
                        .addValue("emptyKm", decimal(t, "emptyKm")));
            }
        }
        return true;
    }

    private boolean tripCompleted(Event e) {
        UUID tripId = uuid(e.p, "tripId");
        if (tripId == null) {
            return false;
        }
        jdbc.update("""
                INSERT INTO trip_facts (trip_id, planned_km, actual_km, planned_cost, actual_cost, completed_at)
                VALUES (:id, :pkm, :akm, :pcost, :acost, CAST(:at AS timestamptz))
                ON CONFLICT (trip_id) DO UPDATE SET
                    planned_km = COALESCE(trip_facts.planned_km, EXCLUDED.planned_km),
                    planned_cost = COALESCE(trip_facts.planned_cost, EXCLUDED.planned_cost),
                    actual_km = EXCLUDED.actual_km, actual_cost = EXCLUDED.actual_cost, completed_at = EXCLUDED.completed_at
                """, params()
                .addValue("id", tripId)
                .addValue("pkm", decimal(e.p, "plannedKm"))
                .addValue("akm", decimal(e.p, "actualKm"))
                .addValue("pcost", decimal(e.p, "plannedCost"))
                .addValue("acost", decimal(e.p, "actualCost"))
                .addValue("at", ts(e.at)));
        return true;
    }

    // ------------------------------------------------------------------------------------------- rfq

    private boolean rfqPublished(Event e) {
        UUID rfqId = uuid(e.p, "rfqId");
        if (rfqId == null) {
            return false;
        }
        ensureRfq(rfqId, uuid(e.p, "buyerCompanyId"), text(e.p, "rfqNumber", "number"));
        Instant at = instant(e.p, "publishedAt");
        jdbc.update("""
                UPDATE rfq_facts SET published_at = COALESCE(published_at, CAST(:at AS timestamptz)),
                    title = COALESCE(CAST(:title AS varchar), title),
                    deadline = COALESCE(CAST(:deadline AS timestamptz), deadline),
                    invited_sellers = COALESCE(CAST(:invited AS integer), invited_sellers)
                WHERE rfq_id = :id
                """, params().addValue("id", rfqId).addValue("at", ts(at == null ? e.at : at))
                .addValue("title", text(e.p, "title"))
                .addValue("deadline", ts(instant(e.p, "deadline")))
                .addValue("invited", count(e.p, "invitedSellerIds")));
        return true;
    }

    private boolean bidSubmitted(Event e) {
        UUID rfqId = uuid(e.p, "rfqId");
        if (rfqId == null) {
            return false;
        }
        ensureRfq(rfqId, null, null);
        jdbc.update("UPDATE rfq_facts SET bids = bids + 1 WHERE rfq_id = :id", params().addValue("id", rfqId));
        return true;
    }

    private boolean rfqAwarded(Event e) {
        UUID rfqId = uuid(e.p, "rfqId");
        if (rfqId == null) {
            return false;
        }
        ensureRfq(rfqId, uuid(e.p, "buyerCompanyId"), text(e.p, "rfqNumber", "number"));
        BigDecimal total = decimal(e.p, "totalNet");
        BigDecimal target = null;
        JsonNode lines = field(e.p, "lines");
        if (lines != null && lines.isArray()) {
            BigDecimal sum = BigDecimal.ZERO;
            BigDecimal targetSum = BigDecimal.ZERO;
            boolean anyTarget = false;
            for (JsonNode line : lines) {
                BigDecimal qty = decimal(line, "quantity", "qty");
                BigDecimal lineTotal = decimal(line, "lineTotalNet", "lineNet");
                BigDecimal unit = decimal(line, "unitPriceNet");
                if (lineTotal == null && qty != null && unit != null) {
                    lineTotal = qty.multiply(unit);
                }
                if (lineTotal != null) {
                    sum = sum.add(lineTotal);
                }
                BigDecimal targetPrice = decimal(line, "targetPriceNet", "targetUnitPriceNet");
                if (targetPrice != null && qty != null) {
                    targetSum = targetSum.add(targetPrice.multiply(qty));
                    anyTarget = true;
                }
            }
            if (total == null) {
                total = sum;
            }
            if (anyTarget) {
                target = targetSum;
            }
        }
        Instant at = instant(e.p, "awardedAt");
        jdbc.update("""
                UPDATE rfq_facts SET awarded_at = COALESCE(awarded_at, CAST(:at AS timestamptz)),
                    awarded_total = COALESCE(awarded_total, 0) + COALESCE(CAST(:total AS numeric), 0),
                    target_total = CASE WHEN CAST(:target AS numeric) IS NULL THEN target_total
                                        ELSE COALESCE(target_total, 0) + CAST(:target AS numeric) END
                WHERE rfq_id = :id
                """, params().addValue("id", rfqId).addValue("at", ts(at == null ? e.at : at))
                .addValue("total", total).addValue("target", target));
        return true;
    }

    /**
     * {@code RfqClosed}: the RFQ stopped accepting offers — at the deadline or early by the buyer ({@code reason}
     * DEADLINE | BUYER). It stays open for the award, so it is NOT a cancellation ({@code cancelled_at} untouched).
     */
    private boolean rfqClosed(Event e) {
        UUID rfqId = uuid(e.p, "rfqId");
        if (rfqId == null) {
            return false;
        }
        ensureRfq(rfqId, uuid(e.p, "buyerCompanyId"), text(e.p, "rfqNumber", "number"));
        Instant closedAt = instant(e.p, "closedAt");
        jdbc.update("""
                UPDATE rfq_facts SET closed_at = COALESCE(closed_at, CAST(:at AS timestamptz)),
                    close_reason = COALESCE(close_reason, CAST(:reason AS varchar)),
                    title = COALESCE(title, CAST(:title AS varchar)),
                    deadline = COALESCE(deadline, CAST(:deadline AS timestamptz)),
                    invited_sellers = COALESCE(CAST(:invited AS integer), invited_sellers),
                    notified_sellers = COALESCE(CAST(:notified AS integer), notified_sellers)
                WHERE rfq_id = :id
                """, params().addValue("id", rfqId).addValue("at", ts(closedAt == null ? e.at : closedAt))
                .addValue("reason", text(e.p, "reason"))
                .addValue("title", text(e.p, "title"))
                .addValue("deadline", ts(instant(e.p, "deadline")))
                .addValue("invited", count(e.p, "invitedSellerIds"))
                .addValue("notified", count(e.p, "notifiedSellerIds")));
        return true;
    }

    /** {@code RfqCancelled}: the buyer withdrew the RFQ (no award will follow). */
    private boolean rfqCancelled(Event e) {
        UUID rfqId = uuid(e.p, "rfqId");
        if (rfqId == null) {
            return false;
        }
        ensureRfq(rfqId, uuid(e.p, "buyerCompanyId"), text(e.p, "rfqNumber", "number"));
        jdbc.update("""
                UPDATE rfq_facts SET cancelled_at = COALESCE(cancelled_at, CAST(:at AS timestamptz)),
                    cancel_reason = COALESCE(cancel_reason, CAST(:reason AS varchar))
                WHERE rfq_id = :id
                """, params().addValue("id", rfqId).addValue("at", ts(e.at)).addValue("reason", text(e.p, "reason")));
        return true;
    }

    /** Size of an id array ({@code null} when the field is absent). */
    private static Integer count(JsonNode node, String name) {
        JsonNode array = field(node, name);
        return array != null && array.isArray() ? array.size() : null;
    }

    private void ensureRfq(UUID rfqId, UUID buyer, String number) {
        jdbc.update("""
                INSERT INTO rfq_facts (rfq_id, buyer_company_id, rfq_number) VALUES (:id, CAST(:buyer AS uuid), :number)
                ON CONFLICT (rfq_id) DO UPDATE SET
                    buyer_company_id = COALESCE(rfq_facts.buyer_company_id, EXCLUDED.buyer_company_id),
                    rfq_number = COALESCE(rfq_facts.rfq_number, EXCLUDED.rfq_number)
                """, params().addValue("id", rfqId).addValue("buyer", buyer).addValue("number", number));
    }

    // ------------------------------------------------------------------------------------------- users

    private boolean company(Event e) {
        UUID companyId = uuid(e.p, "companyId", "id");
        if (companyId == null) {
            return false;
        }
        String capabilities = null;
        JsonNode caps = field(e.p, "capabilities");
        if (caps != null && caps.isArray()) {
            List<String> list = new ArrayList<>();
            caps.forEach(c -> list.add(c.asString()));
            capabilities = String.join(",", list);
        } else if (caps != null) {
            capabilities = caps.asString();
        }
        String kyb = text(e.p, "kybTier", "kybRisk", "riskTier");
        jdbc.update("""
                INSERT INTO company_dim (company_id, name, nip, capabilities, kyb_risk, registered_at, verified_at, blocked,
                                         last_event_at)
                VALUES (:id, :name, :nip, :caps, :kyb, CAST(:registered AS timestamptz), CAST(:verified AS timestamptz),
                        :blocked, CAST(:at AS timestamptz))
                ON CONFLICT (company_id) DO UPDATE SET
                    name = COALESCE(EXCLUDED.name, company_dim.name),
                    nip = COALESCE(EXCLUDED.nip, company_dim.nip),
                    capabilities = COALESCE(EXCLUDED.capabilities, company_dim.capabilities),
                    kyb_risk = COALESCE(EXCLUDED.kyb_risk, company_dim.kyb_risk),
                    registered_at = LEAST(company_dim.registered_at, EXCLUDED.registered_at),
                    verified_at = COALESCE(company_dim.verified_at, EXCLUDED.verified_at),
                    blocked = CASE WHEN :blockedEvent THEN TRUE ELSE company_dim.blocked END,
                    last_event_at = GREATEST(company_dim.last_event_at, EXCLUDED.last_event_at)
                """, params()
                .addValue("id", companyId)
                .addValue("name", text(e.p, "name", "companyName", "legalName"))
                .addValue("nip", text(e.p, "taxId", "nip", "tax_id"))
                .addValue("caps", capabilities)
                .addValue("kyb", kyb == null ? null : kyb.toUpperCase(Locale.ROOT))
                .addValue("registered", ts("CompanyRegistered".equals(e.type)
                        ? firstNonNull(instant(e.p, "registeredAt", "createdAt"), e.at) : instant(e.p, "registeredAt", "createdAt")))
                .addValue("verified", ts("CompanyVerified".equals(e.type)
                        ? firstNonNull(instant(e.p, "verifiedAt"), e.at) : null))
                .addValue("blocked", "CompanyBlocked".equals(e.type))
                .addValue("blockedEvent", "CompanyBlocked".equals(e.type))
                .addValue("at", ts(e.at)));
        return true;
    }

    // ------------------------------------------------------------------------------------------- helpers

    private static Instant firstNonNull(Instant a, Instant b) {
        return a != null ? a : b;
    }

    private static MapSqlParameterSource params() {
        return new MapSqlParameterSource();
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
