package com.marianciuc.nexifly.analytics.forecast.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.ProductStock;

/**
 * Persists a fetched inventory snapshot: {@code product_dim} (identity, upsert) and {@code stock_snapshots} (one row
 * per product and day, overwritten within the day). Joins the caller's write transaction; the HTTP call that produced
 * the snapshot happened before it.
 */
@Service
public class SnapshotStore {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public SnapshotStore(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Product identity only (sku, name, unit), for screens that read a snapshot but start no run (stock health): the
     * purchase-price and cost screens then show names before the first recalculation. Own short transaction.
     */
    @Transactional
    public void saveIdentities(UUID companyId, InventorySnapshot s) {
        upsertIdentities(companyId, s.products());
    }

    /**
     * One statement for all products; a row is written only when its identity differs from the stored one, so a
     * screen that reads an unchanged snapshot writes nothing.
     */
    private void upsertIdentities(UUID companyId, List<ProductStock> products) {
        if (products.isEmpty()) {
            return;
        }
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("""
                INSERT INTO product_dim (company_id, product_id, sku, name, base_unit, group_name, status, updated_at)
                SELECT ?, t.product_id, t.sku, t.name, t.base_unit, t.group_name, t.status, ?
                FROM unnest(?::uuid[], ?::text[], ?::text[], ?::text[], ?::text[], ?::text[])
                     AS t(product_id, sku, name, base_unit, group_name, status)
                ON CONFLICT (company_id, product_id) DO UPDATE SET sku = EXCLUDED.sku, name = EXCLUDED.name,
                    base_unit = EXCLUDED.base_unit, group_name = EXCLUDED.group_name,
                    status = EXCLUDED.status, updated_at = EXCLUDED.updated_at
                WHERE (product_dim.sku, product_dim.name, product_dim.base_unit, product_dim.group_name,
                       product_dim.status)
                      IS DISTINCT FROM (EXCLUDED.sku, EXCLUDED.name, EXCLUDED.base_unit, EXCLUDED.group_name,
                                        EXCLUDED.status)""", ps -> {
                    java.sql.Connection c = ps.getConnection();
                    ps.setObject(1, companyId);
                    ps.setTimestamp(2, now);
                    ps.setArray(3, c.createArrayOf("uuid", products.stream().map(ProductStock::productId).toArray()));
                    ps.setArray(4, text(c, products, ProductStock::sku));
                    ps.setArray(5, text(c, products, ProductStock::name));
                    ps.setArray(6, text(c, products, ProductStock::baseUnit));
                    ps.setArray(7, text(c, products, ProductStock::groupName));
                    ps.setArray(8, text(c, products, ProductStock::status));
                });
    }

    private static java.sql.Array text(java.sql.Connection c, List<ProductStock> products,
                                       Function<ProductStock, String> column) throws java.sql.SQLException {
        return c.createArrayOf("text", products.stream().map(column).toArray());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void save(UUID companyId, InventorySnapshot s, LocalDate today) {
        upsertIdentities(companyId, s.products());
        for (ProductStock p : s.products()) {
            jdbc.update("""
                    INSERT INTO stock_snapshots (company_id, product_id, snapshot_date, on_hand, available, on_order,
                                                 value_net)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (company_id, product_id, snapshot_date) DO UPDATE SET on_hand = EXCLUDED.on_hand,
                        available = EXCLUDED.available, on_order = EXCLUDED.on_order,
                        value_net = EXCLUDED.value_net""",
                    companyId, p.productId(), today, p.onHand(), p.available(), p.onOrder(), p.valueNet());
        }
    }
}
