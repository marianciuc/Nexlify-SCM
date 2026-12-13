package com.marianciuc.nexifly.analytics.profit;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.marianciuc.nexifly.analytics.projection.Json.decimal;
import static com.marianciuc.nexifly.analytics.projection.Json.field;
import static com.marianciuc.nexifly.analytics.projection.Json.instant;
import static com.marianciuc.nexifly.analytics.projection.Json.text;
import static com.marianciuc.nexifly.analytics.projection.Json.uuid;

/**
 * Profit marts {@code profit_facts} / {@code platform_revenue_facts} (note 35 §11 "Связь фактов"). Every handler first
 * records its input in a staging table, then {@link #refresh(UUID)} re-derives the order's mart rows from everything
 * known so far, so the result does not depend on the arrival order of events from different topics. Runs inside the
 * {@code IdempotentConsumer} transaction (exactly-once per eventId and consumer group).
 */
@Slf4j
@Component
public class ProfitMartProjector {

    static final Set<String> CANCELLED = Set.of("CANCELLED", "REJECTED");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    static final String SELLER_DELIVERY = "SELLER";

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public ProfitMartProjector(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** @return true when the event type feeds the profit marts */
    public boolean apply(JsonNode envelope) {
        String type = text(envelope, "eventType", "type");
        if (type == null) {
            return false;
        }
        JsonNode p = field(envelope, "payload");
        if (p == null) {
            p = envelope;
        }
        Instant at = instant(envelope, "occurredAt", "timestamp");
        if (at == null) {
            at = clock.instant();
        }
        UUID eventId = uuid(envelope, "eventId", "id");
        if (eventId == null) {
            eventId = UUID.nameUUIDFromBytes(envelope.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return switch (type) {
            case "OrderSubmitted", "OrderPlaced", "OrderCreated" -> orderSubmitted(p, at);
            case "OrderCompleted" -> orderCompleted(p, at);
            case "OrderCancelled" -> orderCancelled(p, at);
            case "OrderStatusChanged" -> statusChanged(p, at);
            case "CommissionAccrued" -> commissionAccrued(p);
            case "StockReceived" -> stockReceived(p, at);
            case "StockConsumed" -> stockConsumed(eventId, p, at);
            case "CostAdjusted" -> costAdjusted(eventId, p, at);
            case "ShipmentPlanned" -> shipmentPlanned(p);
            default -> false;
        };
    }

    // ------------------------------------------------------------------------------------------- orders

    private boolean orderSubmitted(JsonNode p, Instant at) {
        UUID orderId = uuid(p, "orderId", "id");
        UUID seller = uuid(p, "sellerCompanyId");
        if (orderId == null || seller == null) {
            return false;
        }
        Instant placedAt = instant(p, "submittedAt", "placedAt", "createdAt");
        placedAt = placedAt == null ? at : placedAt;
        LocalDate orderDate = LocalDate.ofInstant(placedAt, clock.getZone());
        UUID buyer = uuid(p, "buyerCompanyId");

        List<Line> lines = new ArrayList<>();
        JsonNode lineNodes = field(p, "lines", "items");
        if (lineNodes != null && lineNodes.isArray()) {
            for (JsonNode l : lineNodes) {
                BigDecimal qty = nz(decimal(l, "qty", "quantity"));
                BigDecimal unitPrice = decimal(l, "unitPriceNet", "unitPrice", "priceNet");
                BigDecimal lineNet = decimal(l, "lineNet", "lineTotalNet", "netTotal");
                if (lineNet == null) {
                    lineNet = unitPrice == null ? BigDecimal.ZERO : qty.multiply(unitPrice);
                }
                String offerId = text(l, "offerId");
                // OrderSubmitted v1 additive snapshots (note 35 §10) win; derivations are the fallback for
                // events of producers that do not send them yet
                BigDecimal unitCostEstimate = decimal(l, "unitCostEstimateNet", "unitCostEstimate");
                BigDecimal unitEstimate = unitCostEstimate != null ? unitCostEstimate : estimatedUnitCost(offerId);
                BigDecimal estimate = unitEstimate == null ? null : unitEstimate.multiply(qty);
                BigDecimal commission = decimal(l, "commissionNet");
                BigDecimal rate = decimal(l, "commissionRatePct");
                if (commission == null && rate != null) {
                    commission = lineNet.multiply(rate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
                }
                String category = text(l, "categoryId", "categoryKey");
                if (category == null) {
                    category = knownCategory(offerId);
                }
                lines.add(new Line(lines.size() + 1, offerId, text(l, "masterProductId", "productId"),
                        category, text(l, "name", "productName"), text(l, "unit", "uom"),
                        qty, money(lineNet), estimate == null ? null : money(estimate),
                        commission, text(l, "priceSource")));
            }
        }
        BigDecimal goods = decimal(p, "goodsNet", "totalNet");
        if (goods == null) {
            goods = lines.stream().map(Line::goods).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        BigDecimal commission = decimal(p, "commissionNet");
        // WS-6 §5.13: the seller's own delivery is the seller's revenue (its goods invoice, no commission)
        boolean sellerDelivery = SELLER_DELIVERY.equals(text(p, "deliveryMode"));
        jdbc.update("""
                INSERT INTO platform_revenue_facts (order_id, order_number, seller_company_id, buyer_company_id, source,
                    placed_at, goods_net, commission_snapshot, commission_net, delivery_price_net, order_date,
                    delivery_mode)
                VALUES (:id, :number, :seller, :buyer, :source, :placed, :goods, :commission, COALESCE(:commission, 0),
                    :delivery, :date, :mode)
                ON CONFLICT (order_id) DO UPDATE SET
                    order_number = EXCLUDED.order_number, seller_company_id = EXCLUDED.seller_company_id,
                    buyer_company_id = EXCLUDED.buyer_company_id, source = EXCLUDED.source,
                    placed_at = EXCLUDED.placed_at, goods_net = EXCLUDED.goods_net,
                    commission_snapshot = EXCLUDED.commission_snapshot,
                    delivery_price_net = EXCLUDED.delivery_price_net, order_date = EXCLUDED.order_date,
                    delivery_mode = EXCLUDED.delivery_mode, origin = 'EVENT'
                """, params()
                .addValue("id", orderId)
                .addValue("number", text(p, "orderNumber", "number"))
                .addValue("seller", seller)
                .addValue("buyer", buyer)
                .addValue("source", text(p, "source"))
                .addValue("placed", ts(placedAt))
                .addValue("goods", money(goods))
                .addValue("commission", commission == null ? null : money(commission))
                .addValue("delivery", sellerDelivery ? money(BigDecimal.ZERO)
                        : money(nz(decimal(p, "deliveryPriceNet", "deliveryNet"))))
                .addValue("date", orderDate)
                .addValue("mode", sellerDelivery ? SELLER_DELIVERY : "PLATFORM"));
        jdbc.update("DELETE FROM profit_facts WHERE order_id = :id", params().addValue("id", orderId));
        for (Line l : lines) {
            jdbc.update("""
                    INSERT INTO profit_facts (order_id, line_no, seller_company_id, buyer_company_id, offer_id,
                        master_product_id, category_id, product_name, unit, qty, goods_net, cogs_estimate,
                        commission_net, price_source, order_date)
                    VALUES (:order, :no, :seller, :buyer, :offer, :master, :category, :name, :unit, :qty, :goods,
                        :estimate, :commission, :source, :date)
                    """, params()
                    .addValue("order", orderId)
                    .addValue("no", l.no())
                    .addValue("seller", seller)
                    .addValue("buyer", buyer)
                    .addValue("offer", l.offerId())
                    .addValue("master", l.masterProductId())
                    .addValue("category", l.categoryId())
                    .addValue("name", l.name())
                    .addValue("unit", l.unit())
                    .addValue("qty", l.qty())
                    .addValue("goods", l.goods())
                    .addValue("estimate", l.cogsEstimate())
                    .addValue("commission", l.commission() == null ? BigDecimal.ZERO : money(l.commission()))
                    .addValue("source", truncate(l.priceSource(), 12))
                    .addValue("date", orderDate));
        }
        refresh(orderId);
        return true;
    }

    private boolean orderCompleted(JsonNode p, Instant at) {
        UUID orderId = uuid(p, "orderId");
        if (orderId == null) {
            return false;
        }
        Instant completedAt = instant(p, "completedAt");
        BigDecimal commission = decimal(p, "commissionNet");
        stage(orderId);
        jdbc.update("""
                UPDATE profit_order_stage SET completed_at = COALESCE(completed_at, CAST(:at AS timestamptz)),
                    commission_closed = COALESCE(CAST(:c AS numeric), commission_closed)
                WHERE order_id = :id
                """, params().addValue("id", orderId).addValue("at", ts(completedAt == null ? at : completedAt))
                .addValue("c", commission == null ? null : money(commission)));
        refresh(orderId);
        return true;
    }

    private boolean orderCancelled(JsonNode p, Instant at) {
        UUID orderId = uuid(p, "orderId");
        if (orderId == null) {
            return false;
        }
        Instant cancelledAt = instant(p, "cancelledAt");
        markCancelled(orderId, cancelledAt == null ? at : cancelledAt);
        return true;
    }

    private boolean statusChanged(JsonNode p, Instant at) {
        UUID orderId = uuid(p, "orderId");
        String to = text(p, "to", "status", "newStatus");
        if (orderId == null || to == null || !CANCELLED.contains(to.toUpperCase(Locale.ROOT))) {
            return false;
        }
        Instant changedAt = instant(p, "at", "changedAt");
        markCancelled(orderId, changedAt == null ? at : changedAt);
        return true;
    }

    private void markCancelled(UUID orderId, Instant at) {
        stage(orderId);
        jdbc.update("UPDATE profit_order_stage SET cancelled_at = COALESCE(cancelled_at, CAST(:at AS timestamptz)) WHERE order_id = :id",
                params().addValue("id", orderId).addValue("at", ts(at)));
        refresh(orderId);
    }

    private boolean commissionAccrued(JsonNode p) {
        UUID orderId = uuid(p, "orderId");
        BigDecimal commission = decimal(p, "commissionNet");
        if (orderId == null || commission == null) {
            return false;
        }
        stage(orderId);
        jdbc.update("UPDATE profit_order_stage SET commission_accrued = :c WHERE order_id = :id",
                params().addValue("id", orderId).addValue("c", money(commission)));
        refresh(orderId);
        return true;
    }

    private void stage(UUID orderId) {
        jdbc.update("INSERT INTO profit_order_stage (order_id) VALUES (:id) ON CONFLICT (order_id) DO NOTHING",
                params().addValue("id", orderId));
    }

    // ------------------------------------------------------------------------------------------- inventory

    private boolean stockReceived(JsonNode p, Instant at) {
        String offerId = text(p, "offerId", "productId");
        String batch = text(p, "batchNumber");
        BigDecimal unitCost = decimal(p, "unitCostNet");
        if (offerId == null || batch == null || unitCost == null) {
            return false;
        }
        jdbc.update("""
                INSERT INTO batch_cost_dim (offer_id, batch_number, unit_cost_net, received_qty, received_at)
                VALUES (:offer, :batch, :cost, :qty, :at)
                ON CONFLICT (offer_id, batch_number) DO UPDATE SET unit_cost_net = EXCLUDED.unit_cost_net,
                    received_qty = COALESCE(EXCLUDED.received_qty, batch_cost_dim.received_qty)
                """, params().addValue("offer", offerId).addValue("batch", batch).addValue("cost", unitCost)
                .addValue("qty", decimal(p, "qty", "quantity")).addValue("at", ts(at)));
        return true;
    }

    private boolean stockConsumed(UUID eventId, JsonNode p, Instant at) {
        UUID orderId = uuid(p, "orderId");
        if (orderId == null) {
            return false;
        }
        record Movement(String offerId, String batch, BigDecimal qty, BigDecimal amount) {
        }
        List<Movement> moved = new ArrayList<>();
        JsonNode movements = field(p, "movements", "lines");
        if (movements != null && movements.isArray()) {
            for (JsonNode m : movements) {
                BigDecimal qty = decimal(m, "qty", "quantity");
                BigDecimal amount = decimal(m, "cogsNet");
                BigDecimal unitCost = decimal(m, "unitCostNet");
                if (amount == null && unitCost != null && qty != null) {
                    amount = unitCost.multiply(qty);
                }
                String batch = text(m, "batchNumber");
                String movedOffer = text(m, "offerId", "productId");
                if (unitCost != null && batch != null && movedOffer != null) {
                    // StockConsumed.movements[].unitCostNet (additive): batch cost known even without StockReceived
                    jdbc.update("""
                            INSERT INTO batch_cost_dim (offer_id, batch_number, unit_cost_net, received_qty, received_at)
                            VALUES (:offer, :batch, :cost, NULL, :at) ON CONFLICT (offer_id, batch_number) DO NOTHING
                            """, params().addValue("offer", movedOffer).addValue("batch", batch)
                            .addValue("cost", unitCost).addValue("at", ts(at)));
                }
                moved.add(new Movement(movedOffer, batch, qty, amount));
            }
        }
        BigDecimal total = decimal(p, "cogsNet");
        if (total == null && !moved.isEmpty() && moved.stream().allMatch(m -> m.amount() != null)) {
            total = moved.stream().map(Movement::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        if (total == null) {
            return false;
        }
        if (moved.isEmpty()) {
            moved.add(new Movement(text(p, "offerId"), null, decimal(p, "qty"), null));
        }
        for (int n = 0; n < moved.size(); n++) {
            Movement m = moved.get(n);
            insertEntry(eventId, n, "CONSUMED", orderId, m.offerId(), m.batch(), m.qty(), m.amount(), money(total), at);
        }
        refresh(orderId);
        return true;
    }

    /** {@code cogsAdjustmentNet} is the PZK delta of all units already issued; each order gets its quantity share. */
    private boolean costAdjusted(UUID eventId, JsonNode p, Instant at) {
        BigDecimal adjustment = decimal(p, "cogsAdjustmentNet");
        JsonNode shares = field(p, "orderShares");
        if (adjustment == null || shares == null || !shares.isArray() || shares.isEmpty()) {
            return false;
        }
        BigDecimal consumed = decimal(p, "consumedQty");
        BigDecimal sharedQty = BigDecimal.ZERO;
        for (JsonNode s : shares) {
            sharedQty = sharedQty.add(nz(decimal(s, "qty")));
        }
        BigDecimal base = consumed != null && consumed.signum() > 0 ? consumed : sharedQty;
        if (base.signum() == 0) {
            return false;
        }
        String offerId = text(p, "offerId");
        Set<UUID> touched = new LinkedHashSet<>();
        int n = 0;
        for (JsonNode s : shares) {
            UUID orderId = uuid(s, "orderId");
            if (orderId == null) {
                orderId = orderByNumber(text(s, "orderNo", "orderNumber"));
            }
            BigDecimal qty = nz(decimal(s, "qty"));
            if (orderId == null || qty.signum() == 0) {
                continue;
            }
            BigDecimal amount = adjustment.multiply(qty).divide(base, 4, RoundingMode.HALF_UP);
            insertEntry(eventId, n++, "ADJUSTMENT", orderId, offerId, text(p, "batchNumber"), qty, amount,
                    money(adjustment), at);
            touched.add(orderId);
        }
        touched.forEach(this::refresh);
        return !touched.isEmpty();
    }

    private void insertEntry(UUID eventId, int no, String kind, UUID orderId, String offerId, String batch, BigDecimal qty,
                             BigDecimal amount, BigDecimal total, Instant at) {
        jdbc.update("""
                INSERT INTO profit_cost_entries (event_id, entry_no, kind, order_id, offer_id, batch_number, qty, amount,
                    event_total, occurred_at)
                VALUES (:event, :no, :kind, :order, :offer, :batch, :qty, :amount, :total, :at)
                ON CONFLICT (event_id, entry_no) DO NOTHING
                """, params().addValue("event", eventId).addValue("no", no).addValue("kind", kind)
                .addValue("order", orderId).addValue("offer", offerId).addValue("batch", batch).addValue("qty", qty)
                .addValue("amount", amount).addValue("total", total).addValue("at", ts(at)));
    }

    // ------------------------------------------------------------------------------------------- logistics

    private boolean shipmentPlanned(JsonNode p) {
        UUID shipmentId = uuid(p, "shipmentId");
        UUID orderId = uuid(p, "orderId");
        String kind = text(p, "kind");
        if (shipmentId == null || orderId == null || (kind != null && !"ORDER".equalsIgnoreCase(kind))) {
            return false;
        }
        String carrierKind = text(p, "carrierKind");
        if (carrierKind != null && !"PLATFORM".equalsIgnoreCase(carrierKind)) {
            return false; // WS-6: a partner fleet's cost is not a platform logistics cost
        }
        jdbc.update("""
                INSERT INTO profit_shipment_costs (shipment_id, order_id, solo_cost_net, allocated_cost_net)
                VALUES (:id, :order, :solo, :alloc)
                ON CONFLICT (shipment_id) DO UPDATE SET order_id = EXCLUDED.order_id,
                    solo_cost_net = COALESCE(EXCLUDED.solo_cost_net, profit_shipment_costs.solo_cost_net),
                    allocated_cost_net = COALESCE(EXCLUDED.allocated_cost_net, profit_shipment_costs.allocated_cost_net)
                """, params().addValue("id", shipmentId).addValue("order", orderId)
                .addValue("solo", decimal(p, "soloCostNet")).addValue("alloc", decimal(p, "allocatedCostNet")));
        refresh(orderId);
        return true;
    }

    // ------------------------------------------------------------------------------------------- derivation

    /**
     * Re-derives one order: line commission (order total split by line revenue, largest remainder; line values from
     * the event are kept when they add up to the total), actual COGS per line from the StockConsumed movements, PZK
     * adjustments, delivery C_alloc and the completion/cancel stamps.
     */
    public void refresh(UUID orderId) {
        List<Map<String, Object>> header = jdbc.queryForList(
                "SELECT commission_snapshot, delivery_mode FROM platform_revenue_facts WHERE order_id = :id",
                params().addValue("id", orderId));
        if (header.isEmpty()) {
            return; // OrderSubmitted not seen yet: staged inputs are applied when it arrives
        }
        List<MartLine> lines = jdbc.query("""
                SELECT line_no, offer_id, qty, goods_net, commission_net FROM profit_facts WHERE order_id = :id ORDER BY line_no
                """, params().addValue("id", orderId), (rs, i) -> new MartLine(rs.getInt("line_no"), rs.getString("offer_id"),
                rs.getBigDecimal("qty"), rs.getBigDecimal("goods_net"), rs.getBigDecimal("commission_net")));
        Map<String, Object> stage = jdbc.queryForList("SELECT * FROM profit_order_stage WHERE order_id = :id",
                params().addValue("id", orderId)).stream().findFirst().orElse(Map.of());

        BigDecimal lineSum = lines.stream().map(MartLine::commission).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal commission = firstNonNull((BigDecimal) stage.get("commission_accrued"),
                (BigDecimal) stage.get("commission_closed"), (BigDecimal) header.getFirst().get("commission_snapshot"),
                lineSum);
        BigDecimal[] lineCommission = lineSum.compareTo(commission) == 0
                ? lines.stream().map(MartLine::commission).toArray(BigDecimal[]::new)
                : Allocation.split(commission, lines.stream().map(MartLine::goods).toList());

        BigDecimal[] cogsActual = consumedCogs(orderId, lines);
        BigDecimal[] adjustment = adjustments(orderId, lines);
        Map<Integer, String> batches = batchesByLine(orderId, lines);
        Instant completedAt = toInstant(stage.get("completed_at"));
        Instant cancelledAt = toInstant(stage.get("cancelled_at"));
        for (int i = 0; i < lines.size(); i++) {
            jdbc.update("""
                    UPDATE profit_facts SET commission_net = :commission, cogs_actual = :actual, cogs_adjustment = :adj,
                        batches = :batches, completed_at = :completed
                    WHERE order_id = :id AND line_no = :no
                    """, params().addValue("id", orderId).addValue("no", lines.get(i).no())
                    .addValue("commission", money(nz(lineCommission[i])))
                    .addValue("actual", cogsActual == null ? null : money(cogsActual[i]))
                    .addValue("adj", money(adjustment[i]))
                    .addValue("batches", truncate(batches.get(lines.get(i).no()), 255))
                    .addValue("completed", ts(completedAt)));
        }
        if (cogsActual != null) {
            backfillEstimates(lines);
        }
        Map<String, Object> ship = jdbc.queryForMap("""
                SELECT SUM(solo_cost_net) AS solo, SUM(allocated_cost_net) AS alloc, COUNT(allocated_cost_net) AS planned
                FROM profit_shipment_costs WHERE order_id = :id
                """, params().addValue("id", orderId));
        boolean planned = ((Number) ship.get("planned")).longValue() > 0;
        // WS-6 §5.13: a seller-carried order has no platform delivery cost - complete without logistics events
        boolean sellerDelivery = SELLER_DELIVERY.equals(header.getFirst().get("delivery_mode"));
        jdbc.update("""
                UPDATE platform_revenue_facts SET commission_net = :commission, delivery_solo_cost = :solo,
                    delivery_alloc_cost = :alloc, completed_at = :completed, cancelled_at = :cancelled
                WHERE order_id = :id
                """, params().addValue("id", orderId)
                .addValue("commission", money(nz(commission)))
                .addValue("solo", sellerDelivery ? money(BigDecimal.ZERO)
                        : planned ? money((BigDecimal) ship.get("solo")) : null)
                .addValue("alloc", sellerDelivery ? money(BigDecimal.ZERO)
                        : planned ? money((BigDecimal) ship.get("alloc")) : null)
                .addValue("completed", ts(completedAt))
                .addValue("cancelled", ts(cancelledAt)));
    }

    /**
     * Σ StockConsumed.cogsNet attributed to lines. A movement's weight is qty × batch landed cost when every movement
     * of the event has a known batch cost (StockReceived), else qty × the line's net unit price; movements are
     * matched to lines by offerId (several lines of one offer share by quantity). Null when nothing was consumed.
     */
    private BigDecimal[] consumedCogs(UUID orderId, List<MartLine> lines) {
        List<Entry> entries = entries(orderId, "CONSUMED");
        if (entries.isEmpty() || lines.isEmpty()) {
            return null;
        }
        BigDecimal[] perLine = zeros(lines.size());
        Map<UUID, List<Entry>> byEvent = new LinkedHashMap<>();
        entries.forEach(e -> byEvent.computeIfAbsent(e.eventId(), k -> new ArrayList<>()).add(e));
        for (List<Entry> event : byEvent.values()) {
            BigDecimal total = nz(event.getFirst().eventTotal());
            boolean explicit = event.stream().allMatch(e -> e.amount() != null);
            boolean batchCosts = event.stream().allMatch(e -> e.batchCost() != null && e.qty() != null);
            List<BigDecimal> weights = new ArrayList<>();
            for (Entry e : event) {
                if (explicit) {
                    weights.add(e.amount());
                } else if (batchCosts) {
                    weights.add(e.qty().multiply(e.batchCost()));
                } else {
                    weights.add(nz(e.qty()).multiply(unitPrice(lines, e.offerId())));
                }
            }
            BigDecimal[] perMovement = Allocation.split(total, weights);
            for (int m = 0; m < event.size(); m++) {
                spread(perLine, lines, event.get(m).offerId(), perMovement[m]);
            }
        }
        return perLine;
    }

    private BigDecimal[] adjustments(UUID orderId, List<MartLine> lines) {
        BigDecimal[] perLine = zeros(lines.size());
        for (Entry e : entries(orderId, "ADJUSTMENT")) {
            spread(perLine, lines, e.offerId(), nz(e.amount()));
        }
        for (int i = 0; i < perLine.length; i++) {
            perLine[i] = money(perLine[i]);
        }
        return perLine;
    }

    /** Adds {@code amount} to the lines of {@code offerId} (by qty), or to all lines by revenue when no line matches. */
    private static void spread(BigDecimal[] perLine, List<MartLine> lines, String offerId, BigDecimal amount) {
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (offerId != null && offerId.equals(lines.get(i).offerId())) {
                idx.add(i);
            }
        }
        List<BigDecimal> weights = new ArrayList<>();
        if (idx.isEmpty()) {
            for (int i = 0; i < lines.size(); i++) {
                idx.add(i);
                weights.add(lines.get(i).goods());
            }
        } else {
            idx.forEach(i -> weights.add(nz(lines.get(i).qty())));
        }
        BigDecimal[] split = Allocation.split(amount, weights);
        for (int k = 0; k < idx.size(); k++) {
            perLine[idx.get(k)] = perLine[idx.get(k)].add(split[k]);
        }
    }

    private Map<Integer, String> batchesByLine(UUID orderId, List<MartLine> lines) {
        Map<Integer, String> result = new LinkedHashMap<>();
        for (MartLine line : lines) {
            Set<String> batches = new LinkedHashSet<>();
            for (Entry e : entries(orderId, "CONSUMED")) {
                if (e.batchNumber() != null && line.offerId() != null && line.offerId().equals(e.offerId())) {
                    batches.add(e.batchNumber());
                }
            }
            result.put(line.no(), batches.isEmpty() ? null : String.join(", ", batches));
        }
        return result;
    }

    private List<Entry> entries(UUID orderId, String kind) {
        return jdbc.query("""
                SELECT e.event_id, e.offer_id, e.batch_number, e.qty, e.amount, e.event_total, b.unit_cost_net
                FROM profit_cost_entries e
                LEFT JOIN batch_cost_dim b ON b.offer_id = e.offer_id AND b.batch_number = e.batch_number
                WHERE e.order_id = :id AND e.kind = :kind
                ORDER BY e.occurred_at, e.event_id, e.entry_no
                """, params().addValue("id", orderId).addValue("kind", kind), (rs, i) -> new Entry(
                rs.getObject("event_id", UUID.class), rs.getString("offer_id"), rs.getString("batch_number"),
                rs.getBigDecimal("qty"), rs.getBigDecimal("amount"), rs.getBigDecimal("event_total"),
                rs.getBigDecimal("unit_cost_net")));
    }

    private static BigDecimal unitPrice(List<MartLine> lines, String offerId) {
        BigDecimal goods = BigDecimal.ZERO;
        BigDecimal qty = BigDecimal.ZERO;
        for (MartLine l : lines) {
            if (offerId != null && offerId.equals(l.offerId())) {
                goods = goods.add(l.goods());
                qty = qty.add(nz(l.qty()));
            }
        }
        return qty.signum() == 0 ? BigDecimal.ONE : goods.divide(qty, 6, RoundingMode.HALF_UP);
    }

    /**
     * Fallback when {@code OrderSubmitted.lines[].unitCostEstimateNet} is absent: the quantity-weighted landed cost
     * of the offer's received batches (StockReceived), else the average actual unit COGS already observed for the
     * offer (StockConsumed of earlier orders). Null when neither is known.
     */
    private BigDecimal estimatedUnitCost(String offerId) {
        if (offerId == null) {
            return null;
        }
        BigDecimal fromBatches = jdbc.queryForObject("""
                SELECT CASE WHEN SUM(COALESCE(received_qty, 0)) > 0
                            THEN SUM(unit_cost_net * received_qty) / SUM(received_qty)
                            ELSE AVG(unit_cost_net) END
                FROM batch_cost_dim WHERE offer_id = :offer
                """, params().addValue("offer", offerId), BigDecimal.class);
        if (fromBatches != null) {
            return fromBatches;
        }
        return jdbc.queryForObject("""
                SELECT CASE WHEN SUM(qty) > 0 THEN SUM(cogs_actual) / SUM(qty) END
                FROM profit_facts WHERE offer_id = :offer AND cogs_actual IS NOT NULL
                """, params().addValue("offer", offerId), BigDecimal.class);
    }

    /**
     * Fallback for a line without {@code categoryId}: the category last seen for the offer in the profit marts, else
     * in the order line projection. Null when the offer was never categorised.
     */
    private String knownCategory(String offerId) {
        if (offerId == null) {
            return null;
        }
        List<String> known = jdbc.queryForList("""
                SELECT category_id FROM profit_facts WHERE offer_id = :offer AND category_id IS NOT NULL
                ORDER BY order_date DESC LIMIT 1
                """, params().addValue("offer", offerId), String.class);
        if (!known.isEmpty()) {
            return known.getFirst();
        }
        known = jdbc.queryForList("""
                SELECT category_key FROM order_line_facts WHERE offer_id = :offer AND category_key IS NOT NULL LIMIT 1
                """, params().addValue("offer", offerId), String.class);
        return known.isEmpty() ? null : known.getFirst();
    }

    /** A first actual COGS of an offer gives every not-yet-picked line of that offer without an estimate one. */
    private void backfillEstimates(List<MartLine> lines) {
        lines.stream().map(MartLine::offerId).filter(java.util.Objects::nonNull).distinct().forEach(offer -> {
            BigDecimal unit = estimatedUnitCost(offer);
            if (unit != null) {
                jdbc.update("""
                        UPDATE profit_facts SET cogs_estimate = ROUND(qty * :unit, 2)
                        WHERE offer_id = :offer AND cogs_estimate IS NULL AND cogs_actual IS NULL
                        """, params().addValue("offer", offer).addValue("unit", unit));
            }
        });
    }

    private UUID orderByNumber(String number) {
        if (number == null) {
            return null;
        }
        return jdbc.query("SELECT order_id FROM platform_revenue_facts WHERE order_number = :n",
                params().addValue("n", number), (rs, i) -> rs.getObject(1, UUID.class)).stream().findFirst().orElse(null);
    }

    // ------------------------------------------------------------------------------------------- helpers

    record Line(int no, String offerId, String masterProductId, String categoryId, String name, String unit,
                BigDecimal qty, BigDecimal goods, BigDecimal cogsEstimate, BigDecimal commission, String priceSource) {
    }

    record MartLine(int no, String offerId, BigDecimal qty, BigDecimal goods, BigDecimal commission) {
    }

    record Entry(UUID eventId, String offerId, String batchNumber, BigDecimal qty, BigDecimal amount,
                 BigDecimal eventTotal, BigDecimal batchCost) {
    }

    private static BigDecimal[] zeros(int n) {
        BigDecimal[] a = new BigDecimal[n];
        java.util.Arrays.fill(a, BigDecimal.ZERO);
        return a;
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... values) {
        for (T v : values) {
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private static Instant toInstant(Object value) {
        if (value instanceof Timestamp t) {
            return t.toInstant();
        }
        if (value instanceof java.time.OffsetDateTime o) {
            return o.toInstant();
        }
        return null;
    }

    static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private static MapSqlParameterSource params() {
        return new MapSqlParameterSource();
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    static BigDecimal pct(BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? BigDecimal.ZERO : part.multiply(HUNDRED).divide(whole, 4, RoundingMode.HALF_UP);
    }
}
