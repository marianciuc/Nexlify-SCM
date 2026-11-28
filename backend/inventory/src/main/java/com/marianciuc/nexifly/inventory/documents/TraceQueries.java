package com.marianciuc.nexifly.inventory.documents;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Read-only SQL for the traceability graph (vault note 34 §8): links between batches through inter-warehouse moves
 * (MM documents and stock transfers), open reservations, shipments that consumed a reservation and buyer names of
 * the picking queue. Plain SQL keeps the {@code documents} slice free of new package dependencies.
 */
@Component
public class TraceQueries {

    /** A moved quantity between two batches. */
    public record Link(UUID batchId, String documentNo, int quantity, java.time.Instant at) {
    }

    /** Holding reservation line on a batch. */
    public record OpenReservation(UUID batchId, UUID reservationId, UUID orderId, String orderNo, String status,
                                  int quantity) {
    }

    /** An order that took (WZ) or holds (reservation) stock of the given batches — BL-50 recall recipients. */
    public record AffectedOrder(UUID orderId, String orderNo, UUID buyerCompanyId, String buyerName, int issued,
                                int reserved) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public TraceQueries(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Batches the stock of {@code batchId} moved into (FORWARD): MM documents + received transfer lines. */
    public List<Link> movedInto(UUID batchId) {
        MapSqlParameterSource p = new MapSqlParameterSource("b", batchId);
        List<Link> out = new java.util.ArrayList<>(jdbc.query("""
                SELECT DISTINCT dst.batch_id, dst.document_no, dst.quantity, dst.at
                FROM batch_movements src
                JOIN batches s ON s.id = src.batch_id
                JOIN batch_movements dst ON dst.document_no = src.document_no AND dst.quantity > 0
                JOIN batches d ON d.id = dst.batch_id
                WHERE src.batch_id = :b AND src.document_type = 'MM' AND src.quantity < 0
                  AND d.id <> s.id AND d.seller_company_id = s.seller_company_id AND d.batch_no = s.batch_no
                  AND d.offer_id = s.offer_id
                ORDER BY dst.at
                """, p, (rs, i) -> new Link(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3),
                rs.getTimestamp(4).toInstant())));
        out.addAll(jdbc.query("""
                SELECT l.dest_batch_id, COALESCE(t.mm_out, t.number), COALESCE(l.received_qty, l.qty), COALESCE(t.received_at, t.created_at)
                FROM stock_transfer_lines l JOIN stock_transfers t ON t.id = l.transfer_id
                WHERE l.source_batch_id = :b AND l.dest_batch_id IS NOT NULL AND l.dest_batch_id <> :b
                ORDER BY 4
                """, p, (rs, i) -> new Link(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3),
                rs.getTimestamp(4).toInstant())));
        return dedupe(out);
    }

    /** Batches the stock of {@code batchId} came from (BACKWARD). */
    public List<Link> movedFrom(UUID batchId) {
        MapSqlParameterSource p = new MapSqlParameterSource("b", batchId);
        List<Link> out = new java.util.ArrayList<>(jdbc.query("""
                SELECT DISTINCT src.batch_id, src.document_no, -src.quantity, src.at
                FROM batch_movements dst
                JOIN batches d ON d.id = dst.batch_id
                JOIN batch_movements src ON src.document_no = dst.document_no AND src.quantity < 0
                JOIN batches s ON s.id = src.batch_id
                WHERE dst.batch_id = :b AND dst.document_type = 'MM' AND dst.quantity > 0
                  AND s.id <> d.id AND s.seller_company_id = d.seller_company_id AND s.batch_no = d.batch_no
                  AND s.offer_id = d.offer_id
                ORDER BY src.at
                """, p, (rs, i) -> new Link(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3),
                rs.getTimestamp(4).toInstant())));
        out.addAll(jdbc.query("""
                SELECT l.source_batch_id, COALESCE(t.mm_out, t.number), COALESCE(l.received_qty, l.qty), COALESCE(t.received_at, t.created_at)
                FROM stock_transfer_lines l JOIN stock_transfers t ON t.id = l.transfer_id
                WHERE l.dest_batch_id = :b AND l.source_batch_id <> :b
                ORDER BY 4
                """, p, (rs, i) -> new Link(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3),
                rs.getTimestamp(4).toInstant())));
        return dedupe(out);
    }

    public List<OpenReservation> openReservations(Collection<UUID> batchIds) {
        if (batchIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT l.batch_id, r.id, r.order_id, r.order_number, r.status, l.qty - l.consumed_qty
                FROM reservation_lines l JOIN reservations r ON r.id = l.reservation_id
                WHERE l.batch_id IN (:ids) AND r.status IN ('ACTIVE','CONFIRMED') AND l.qty > l.consumed_qty
                ORDER BY r.created_at
                """, new MapSqlParameterSource("ids", new LinkedHashSet<>(batchIds)),
                (rs, i) -> new OpenReservation(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5), rs.getInt(6)));
    }

    /** Open reservation lines of one order at one seller. */
    public List<OpenReservation> openReservationsOfOrder(UUID orderId, UUID sellerCompanyId) {
        MapSqlParameterSource p = new MapSqlParameterSource("o", orderId).addValue("c", sellerCompanyId);
        return jdbc.query("""
                SELECT l.batch_id, r.id, r.order_id, r.order_number, r.status, l.qty - l.consumed_qty
                FROM reservation_lines l JOIN reservations r ON r.id = l.reservation_id
                WHERE r.order_id = :o AND (CAST(:c AS uuid) IS NULL OR r.seller_company_id = :c)
                  AND r.status IN ('ACTIVE','CONFIRMED') AND l.qty > l.consumed_qty
                ORDER BY r.created_at
                """, p, (rs, i) -> new OpenReservation(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5), rs.getInt(6)));
    }

    /** orderId → shipment ids that consumed a reservation of the order (ConsumeStock, note 34 §7.2). */
    public Map<UUID, Set<UUID>> shipments(Collection<UUID> orderIds) {
        Map<UUID, Set<UUID>> out = new HashMap<>();
        if (orderIds.isEmpty()) {
            return out;
        }
        jdbc.query("""
                SELECT r.order_id, c.shipment_id FROM reservation_consumptions c
                JOIN reservations r ON r.id = c.reservation_id
                WHERE r.order_id IN (:ids) ORDER BY c.consumed_at
                """, new MapSqlParameterSource("ids", new LinkedHashSet<>(orderIds)), rs -> {
            out.computeIfAbsent(rs.getObject(1, UUID.class), k -> new LinkedHashSet<>()).add(rs.getObject(2, UUID.class));
        });
        return out;
    }

    /** orderId → buyer display name from the picking queue (WZ movements of the saga carry no name). */
    public Map<UUID, String> buyerNames(Collection<UUID> orderIds) {
        Map<UUID, String> out = new HashMap<>();
        if (orderIds.isEmpty()) {
            return out;
        }
        jdbc.query("""
                SELECT order_id, MAX(buyer_name) FROM fulfilment_orders
                WHERE order_id IN (:ids) AND buyer_name <> '' GROUP BY order_id
                """, new MapSqlParameterSource("ids", new LinkedHashSet<>(orderIds)), rs -> {
            out.put(rs.getObject(1, UUID.class), rs.getString(2));
        });
        return out;
    }

    /** Order id behind an order number (WZ movements or reservations of the seller); null when unknown. */
    public UUID orderIdByNumber(String orderNo, UUID sellerCompanyId) {
        MapSqlParameterSource p = new MapSqlParameterSource("n", orderNo).addValue("c", sellerCompanyId);
        List<UUID> ids = jdbc.query("""
                SELECT m.order_id FROM batch_movements m JOIN batches b ON b.id = m.batch_id
                WHERE m.order_no = :n AND m.order_id IS NOT NULL AND (CAST(:c AS uuid) IS NULL OR b.seller_company_id = :c)
                UNION
                SELECT r.order_id FROM reservations r
                WHERE r.order_number = :n AND (CAST(:c AS uuid) IS NULL OR r.seller_company_id = :c)
                LIMIT 1
                """, p, (rs, i) -> rs.getObject(1, UUID.class));
        return ids.isEmpty() ? null : ids.getFirst();
    }

    /**
     * Orders on the forward trace of {@code batchIds} (BL-50): net WZ issues per order plus open reservation lines;
     * the buyer comes from the WZ movement, else from the reservation (ReserveStock carries it), else from the picking
     * queue. Ordered by the first touch of the batch stock.
     */
    public List<AffectedOrder> recallAffected(Collection<UUID> batchIds) {
        if (batchIds.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource p = new MapSqlParameterSource("ids", new LinkedHashSet<>(batchIds));
        Map<UUID, AffectedOrder> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT m.order_id, MAX(m.order_no), MAX(CAST(m.buyer_company_id AS text)), MAX(m.buyer_name),
                       -SUM(m.quantity), MIN(m.at)
                FROM batch_movements m
                WHERE m.batch_id IN (:ids) AND m.document_type = 'WZ' AND m.order_id IS NOT NULL
                GROUP BY m.order_id HAVING SUM(m.quantity) < 0
                ORDER BY 6
                """, p, rs -> {
            UUID order = rs.getObject(1, UUID.class);
            String buyer = rs.getString(3);
            out.put(order, new AffectedOrder(order, rs.getString(2), buyer == null ? null : UUID.fromString(buyer),
                    rs.getString(4), rs.getInt(5), 0));
        });
        jdbc.query("""
                SELECT r.order_id, MAX(r.order_number), MAX(CAST(r.buyer_company_id AS text)), SUM(l.qty - l.consumed_qty),
                       MIN(r.created_at)
                FROM reservation_lines l JOIN reservations r ON r.id = l.reservation_id
                WHERE l.batch_id IN (:ids) AND r.status IN ('ACTIVE','CONFIRMED') AND l.qty > l.consumed_qty
                GROUP BY r.order_id ORDER BY 5
                """, p, rs -> {
            UUID order = rs.getObject(1, UUID.class);
            String buyer = rs.getString(3);
            int reserved = rs.getInt(4);
            out.merge(order, new AffectedOrder(order, rs.getString(2), buyer == null ? null : UUID.fromString(buyer),
                    null, 0, reserved), (a, b) -> new AffectedOrder(a.orderId(), a.orderNo() != null ? a.orderNo() : b.orderNo(),
                    a.buyerCompanyId() != null ? a.buyerCompanyId() : b.buyerCompanyId(), a.buyerName(), a.issued(),
                    a.reserved() + b.reserved()));
        });
        if (out.isEmpty()) {
            return List.of();
        }
        Map<UUID, UUID> buyers = new HashMap<>();
        Map<UUID, String> names = new HashMap<>();
        jdbc.query("""
                SELECT order_id, MAX(CAST(buyer_company_id AS text)) FROM reservations
                WHERE order_id IN (:ids) AND buyer_company_id IS NOT NULL GROUP BY order_id
                """, new MapSqlParameterSource("ids", out.keySet()), rs -> {
            buyers.put(rs.getObject(1, UUID.class), UUID.fromString(rs.getString(2)));
        });
        jdbc.query("""
                SELECT order_id, MAX(CAST(buyer_company_id AS text)), MAX(buyer_name) FROM fulfilment_orders
                WHERE order_id IN (:ids) GROUP BY order_id
                """, new MapSqlParameterSource("ids", out.keySet()), rs -> {
            UUID order = rs.getObject(1, UUID.class);
            if (rs.getString(2) != null) {
                buyers.putIfAbsent(order, UUID.fromString(rs.getString(2)));
            }
            if (rs.getString(3) != null && !rs.getString(3).isBlank()) {
                names.put(order, rs.getString(3));
            }
        });
        return out.values().stream().map(a -> new AffectedOrder(a.orderId(), a.orderNo(),
                a.buyerCompanyId() != null ? a.buyerCompanyId() : buyers.get(a.orderId()),
                a.buyerName() != null && !a.buyerName().isBlank() ? a.buyerName() : names.get(a.orderId()),
                a.issued(), a.reserved())).toList();
    }

    private static List<Link> dedupe(List<Link> links) {
        Map<UUID, Link> byBatch = new LinkedHashMap<>();
        for (Link l : links) {
            byBatch.merge(l.batchId(), l, (a, b) -> a.documentNo().equals(b.documentNo()) ? a
                    : new Link(a.batchId(), a.documentNo(), a.quantity() + b.quantity(), a.at()));
        }
        return List.copyOf(byBatch.values());
    }
}
