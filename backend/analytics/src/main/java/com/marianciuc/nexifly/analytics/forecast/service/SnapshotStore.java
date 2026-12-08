package com.marianciuc.nexifly.analytics.forecast.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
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
        Timestamp now = Timestamp.from(clock.instant());
        for (ProductStock p : s.products()) {
            jdbc.update("""
                    INSERT INTO product_dim (company_id, product_id, sku, name, base_unit, group_name, status, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (company_id, product_id) DO UPDATE SET sku = EXCLUDED.sku, name = EXCLUDED.name,
                        base_unit = EXCLUDED.base_unit, group_name = EXCLUDED.group_name,
                        status = EXCLUDED.status, updated_at = EXCLUDED.updated_at""",
                    companyId, p.productId(), p.sku(), p.name(), p.baseUnit(), p.groupName(), p.status(), now);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void save(UUID companyId, InventorySnapshot s, LocalDate today) {
        Timestamp now = Timestamp.from(clock.instant());
        for (ProductStock p : s.products()) {
            jdbc.update("""
                    INSERT INTO product_dim (company_id, product_id, sku, name, base_unit, group_name, status, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (company_id, product_id) DO UPDATE SET sku = EXCLUDED.sku, name = EXCLUDED.name,
                        base_unit = EXCLUDED.base_unit, group_name = EXCLUDED.group_name,
                        status = EXCLUDED.status, updated_at = EXCLUDED.updated_at""",
                    companyId, p.productId(), p.sku(), p.name(), p.baseUnit(), p.groupName(), p.status(), now);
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

    public Map<UUID, ProductStock> byProduct(InventorySnapshot s) {
        Map<UUID, ProductStock> m = new LinkedHashMap<>();
        for (ProductStock p : s.products()) {
            m.put(p.productId(), p);
        }
        return m;
    }
}
