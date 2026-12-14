package com.marianciuc.nexifly.inventory.stock;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.StockLevelChangeView;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Who changed which reorder point, max level or reorder quantity, when and from where (V30). Written in the
 * transaction of the stock-level write; a write that changes nothing leaves no row.
 */
@Component
public class StockLevelHistory {

    static final String MANUAL = "MANUAL";
    static final String FORECAST = "FORECAST";
    /** IMPORT exists in the table for a server-side import path; a request body cannot name it. */
    static final Set<String> ACCEPTED = Set.of(MANUAL, FORECAST);

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public StockLevelHistory(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Records the change from the current values of {@code before} to the new ones; call before mutating it. */
    void record(StockLevelSetting before, Integer newReorderPoint, Integer newMaxLevel, Integer newReorderQty,
                String source, UUID forecastRunId) {
        write(before, before.getReorderPoint(), before.getMaxLevel(), before.getReorderQty(), newReorderPoint,
                newMaxLevel, newReorderQty, source, forecastRunId);
    }

    /** The row was just created: every old value is "none". */
    void recordCreated(StockLevelSetting created, Integer newReorderPoint, Integer newMaxLevel,
                       Integer newReorderQty, String source, UUID forecastRunId) {
        write(created, null, null, null, newReorderPoint, newMaxLevel, newReorderQty, source, forecastRunId);
    }

    private void write(StockLevelSetting s, Integer oldPoint, Integer oldMax, Integer oldQty, Integer newPoint,
                       Integer newMax, Integer newQty, String source, UUID forecastRunId) {
        if (Objects.equals(oldPoint, newPoint) && Objects.equals(oldMax, newMax) && Objects.equals(oldQty, newQty)) {
            return;
        }
        UUID company = Caller.companyId();
        Instant now = clock.instant();
        String actor = TenantContext.current().map(CurrentUser::email).filter(e -> !e.isBlank())
                .orElseGet(Caller::actor);
        jdbc.update("""
                INSERT INTO stock_level_changes (id, company_id, product_id, warehouse_id, at, actor_id, actor_email,
                    source, forecast_run_id, old_reorder_point, new_reorder_point, old_max_level, new_max_level,
                    old_reorder_qty, new_reorder_qty)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", UUID.randomUUID(), company, s.getOfferId(),
                s.getWarehouseId(), Timestamp.from(now), Caller.userIdOrNull(), actor, source, forecastRunId, oldPoint,
                newPoint, oldMax, newMax, oldQty, newQty);
        jdbc.update("UPDATE stock_levels SET updated_at = ?, updated_by = ? WHERE id = ?", Timestamp.from(now), actor,
                s.getId());
    }

    /** Newest first; {@code limit} is clamped to 1…100. A product of another company is 404. */
    List<StockLevelChangeView> list(UUID productId, int limit) {
        UUID company = Caller.companyId();
        Integer known = jdbc.queryForObject("SELECT count(*) FROM products WHERE id = ? AND company_id = ?",
                Integer.class, productId, company);
        if (known == null || known == 0) {
            throw new NotFoundException("PRODUCT_NOT_FOUND", "Product not found");
        }
        int n = Math.max(1, Math.min(100, limit));
        return jdbc.query("""
                SELECT c.*, w.code AS warehouse_code
                FROM stock_level_changes c JOIN warehouses w ON w.id = c.warehouse_id
                WHERE c.company_id = ? AND c.product_id = ?
                ORDER BY c.at DESC, c.id DESC LIMIT ?""", (rs, i) -> new StockLevelChangeView(
                rs.getString("id"), rs.getTimestamp("at").toInstant().toString(), rs.getString("actor_email"),
                rs.getString("source"), rs.getString("forecast_run_id"), rs.getString("warehouse_id"),
                rs.getString("warehouse_code"), integer(rs, "old_reorder_point"), integer(rs, "new_reorder_point"),
                integer(rs, "old_max_level"), integer(rs, "new_max_level"), integer(rs, "old_reorder_qty"),
                integer(rs, "new_reorder_qty")), company, productId, n);
    }

    private static Integer integer(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }
}
