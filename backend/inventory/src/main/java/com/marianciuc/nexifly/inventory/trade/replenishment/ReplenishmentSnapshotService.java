package com.marianciuc.nexifly.inventory.trade.replenishment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.trade.replenishment.ReplenishmentSnapshotDtos.AgeBucket;
import com.marianciuc.nexifly.inventory.trade.replenishment.ReplenishmentSnapshotDtos.Level;
import com.marianciuc.nexifly.inventory.trade.replenishment.ReplenishmentSnapshotDtos.ProductStock;
import com.marianciuc.nexifly.inventory.trade.replenishment.ReplenishmentSnapshotDtos.ReplenishmentSnapshot;
import com.marianciuc.nexifly.inventory.trade.replenishment.ReplenishmentSnapshotDtos.SupplierRef;

/**
 * Stock, ageing, on-order quantities, reorder points and last supplier of every product of a company: seven
 * statements, one per block, whatever the number of products. Stock sums use the definitions of
 * {@code StockLevelService.levels()} over the company's warehouses.
 */
@Service
public class ReplenishmentSnapshotService {

    static final List<String> BUCKETS = List.of("D0_30", "D31_90", "D91_180", "D181_365", "D365_PLUS");

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public ReplenishmentSnapshotService(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private record Qty(int onHand, int reserved, int blocked, BigDecimal valueNet, Instant lastReceipt) {
    }

    public ReplenishmentSnapshot snapshot(UUID companyId) {
        return snapshot(companyId, null);
    }

    /** @param productId when set, only that product's blocks (one row at most); its company still scopes every read */
    @Transactional(readOnly = true)
    public ReplenishmentSnapshot snapshot(UUID companyId, UUID productId) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, NexlifyTime.ZONE);
        MapSqlParameterSource p = new MapSqlParameterSource("c", companyId).addValue("today", today);
        if (productId != null) {
            p.addValue("pid", productId);
        }
        String onlyBatch = only(productId, "b.offer_id");

        Map<UUID, Qty> qty = new HashMap<>();
        jdbc.query("""
                SELECT b.offer_id, SUM(b.on_hand) AS on_hand, SUM(b.reserved) AS reserved, SUM(b.blocked) AS blocked,
                       SUM(b.on_hand * b.unit_cost) AS value, MAX(b.received_at) AS last_receipt
                FROM batches b JOIN warehouses w ON w.id = b.warehouse_id
                WHERE w.owner_company_id = :c""" + onlyBatch + """
                GROUP BY b.offer_id""", p, rs -> {
                    qty.put(rs.getObject("offer_id", UUID.class), new Qty(rs.getInt("on_hand"), rs.getInt("reserved"),
                            rs.getInt("blocked"), rs.getBigDecimal("value"), instant(rs, "last_receipt")));
                });

        Map<UUID, Map<String, AgeBucket>> ageing = new HashMap<>();
        jdbc.query("""
                SELECT offer_id, bucket, SUM(on_hand) AS qty, SUM(on_hand * unit_cost) AS value FROM (
                    SELECT b.offer_id, b.on_hand, b.unit_cost,
                           CASE WHEN age <= 30 THEN 'D0_30' WHEN age <= 90 THEN 'D31_90' WHEN age <= 180 THEN 'D91_180'
                                WHEN age <= 365 THEN 'D181_365' ELSE 'D365_PLUS' END AS bucket
                    FROM (SELECT b.*, (CAST(:today AS date) - CAST(b.received_at AT TIME ZONE 'Europe/Warsaw' AS date)) AS age
                          FROM batches b JOIN warehouses w ON w.id = b.warehouse_id
                          WHERE w.owner_company_id = :c AND b.on_hand > 0""" + onlyBatch + """
                          ) b
                ) x GROUP BY offer_id, bucket""", p, rs -> {
                    ageing.computeIfAbsent(rs.getObject("offer_id", UUID.class), k -> new HashMap<>())
                            .put(rs.getString("bucket"), new AgeBucket(rs.getString("bucket"), rs.getInt("qty"),
                                    money(rs.getBigDecimal("value"))));
                });

        Map<UUID, Integer> onOrder = new HashMap<>();
        jdbc.query("""
                SELECT l.product_id, SUM(GREATEST(l.base_quantity - l.received_base, 0)) AS open_qty
                FROM purchase_order_lines l JOIN purchase_orders o ON o.id = l.order_id
                WHERE o.company_id = :c AND o.status IN ('SENT', 'PARTIALLY_RECEIVED')""" + only(productId, "l.product_id") + """
                GROUP BY l.product_id""", p, rs -> {
                    onOrder.put(rs.getObject("product_id", UUID.class), rs.getInt("open_qty"));
                });

        Map<UUID, List<Level>> levels = new HashMap<>();
        jdbc.query("""
                SELECT sl.offer_id, sl.warehouse_id, w.code, sl.reorder_point, sl.max_level, sl.reorder_qty
                FROM stock_levels sl JOIN warehouses w ON w.id = sl.warehouse_id
                WHERE w.owner_company_id = :c""" + only(productId, "sl.offer_id") + """
                ORDER BY w.code""", p, rs -> {
                    levels.computeIfAbsent(rs.getObject("offer_id", UUID.class), k -> new ArrayList<>())
                            .add(new Level(rs.getObject("warehouse_id", UUID.class), rs.getString("code"),
                                    rs.getInt("reorder_point"), (Integer) rs.getObject("max_level"),
                                    (Integer) rs.getObject("reorder_qty")));
                });

        Map<UUID, Instant> lastIssue = new HashMap<>();
        jdbc.query("""
                SELECT b.offer_id, MAX(m.at) AS last_issue
                FROM batch_movements m JOIN batches b ON b.id = m.batch_id
                JOIN warehouses w ON w.id = b.warehouse_id
                WHERE w.owner_company_id = :c AND m.document_type = 'WZ' AND m.quantity < 0
                  AND NOT EXISTS (SELECT 1 FROM stock_documents d
                                  WHERE d.owner_company_id = :c AND d.number = m.document_no AND d.status = 'CANCELLED')""" + onlyBatch + """
                GROUP BY b.offer_id""", p, rs -> {
                    lastIssue.put(rs.getObject("offer_id", UUID.class), instant(rs, "last_issue"));
                });

        Map<UUID, SupplierRef> supplier = new HashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (l.offer_id) l.offer_id, po.counterparty_id, COALESCE(po.cp_name, cp.name) AS name
                FROM stock_documents d
                JOIN stock_document_lines l ON l.document_id = d.id
                JOIN purchase_orders po ON po.id = d.purchase_order_id
                LEFT JOIN counterparties cp ON cp.id = po.counterparty_id
                WHERE d.owner_company_id = :c AND d.type = 'PZ' AND d.status = 'POSTED' AND l.offer_id IS NOT NULL""" + only(productId, "l.offer_id") + """
                ORDER BY l.offer_id, d.posted_at DESC, d.id""", p, rs -> {
                    supplier.put(rs.getObject("offer_id", UUID.class),
                            new SupplierRef(rs.getObject("counterparty_id", UUID.class), rs.getString("name")));
                });

        List<ProductStock> out = new ArrayList<>();
        jdbc.query("""
                SELECT id, sku, name, base_unit, group_name, status FROM products
                WHERE company_id = :c""" + only(productId, "id") + """
                ORDER BY sku, id""", p, rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    Qty q = qty.getOrDefault(id, new Qty(0, 0, 0, BigDecimal.ZERO, null));
                    String status = rs.getString("status");
                    if (!"ACTIVE".equals(status) && q.onHand() <= 0) {
                        return;
                    }
                    BigDecimal value = money(q.valueNet());
                    BigDecimal avg = q.onHand() > 0
                            ? q.valueNet().divide(BigDecimal.valueOf(q.onHand()), 4, RoundingMode.HALF_UP) : null;
                    Map<String, AgeBucket> buckets = ageing.getOrDefault(id, Map.of());
                    List<AgeBucket> age = new ArrayList<>();
                    for (String b : BUCKETS) {
                        age.add(buckets.getOrDefault(b, new AgeBucket(b, 0, money(BigDecimal.ZERO))));
                    }
                    out.add(new ProductStock(id, rs.getString("sku"), rs.getString("name"), rs.getString("base_unit"),
                            rs.getString("group_name"), status, q.onHand(), q.reserved(), q.blocked(),
                            q.onHand() - q.reserved() - q.blocked(), onOrder.getOrDefault(id, 0), value, avg, age,
                            q.lastReceipt(), lastIssue.get(id), levels.getOrDefault(id, List.of()), supplier.get(id)));
                });
        return new ReplenishmentSnapshot(now, out);
    }

    /** SQL fragment (with surrounding spaces) restricting {@code column} to the one product, a space without one. */
    private static String only(UUID productId, String column) {
        return productId == null ? " " : " AND " + column + " = :pid ";
    }

    private static BigDecimal money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static Instant instant(ResultSet rs, String column) throws java.sql.SQLException {
        java.sql.Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
