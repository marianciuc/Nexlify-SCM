package com.marianciuc.nexifly.inventory.trade.sales;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.time.NexlifyTime;

/**
 * Informational stock indicator of a sales order. Read-only: an order never reserves, so nothing here writes
 * {@code batches}.
 */
@Component
public class Availability {

    /** In base units; {@code afterOtherOrders} may be negative. */
    public record Level(long now, long afterOtherOrders) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public Availability(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * {@code now}: the available quantity of the non-recalled, non-expired batches of the product in the warehouse;
     * {@code afterOtherOrders}: that minus what the other open (CONFIRMED / PARTIALLY_ISSUED) orders of the company
     * for the warehouse still have to issue. {@code excludeOrderId} (may be null) is left out of the second sum.
     */
    @Transactional(readOnly = true)
    public Map<UUID, Level> compute(UUID companyId, UUID warehouseId, Collection<UUID> productIds, UUID excludeOrderId) {
        Map<UUID, Level> out = new HashMap<>();
        if (productIds == null || productIds.isEmpty()) {
            return out;
        }
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        MapSqlParameterSource p = new MapSqlParameterSource("company", companyId).addValue("wh", warehouseId)
                .addValue("ids", productIds).addValue("today", today).addValue("exclude", excludeOrderId);
        Map<UUID, Long> stock = new HashMap<>();
        jdbc.query("""
                SELECT offer_id, SUM(GREATEST(0, on_hand - reserved - blocked))
                FROM batches
                WHERE seller_company_id = :company AND warehouse_id = :wh AND offer_id IN (:ids)
                  AND recalled_at IS NULL AND status <> 'RECALLED' AND (expires_at IS NULL OR expires_at >= :today)
                GROUP BY offer_id
                """, p, rs -> {
            stock.put(rs.getObject(1, UUID.class), rs.getLong(2));
        });
        Map<UUID, Long> open = new HashMap<>();
        jdbc.query("""
                SELECT l.product_id, SUM(GREATEST(0, l.base_quantity - l.issued_base))
                FROM sales_order_lines l JOIN sales_orders o ON o.id = l.order_id
                WHERE o.company_id = :company AND o.warehouse_id = :wh AND l.product_id IN (:ids)
                  AND o.status IN ('CONFIRMED', 'PARTIALLY_ISSUED')
                  AND (CAST(:exclude AS uuid) IS NULL OR o.id <> CAST(:exclude AS uuid))
                GROUP BY l.product_id
                """, p, rs -> {
            open.put(rs.getObject(1, UUID.class), rs.getLong(2));
        });
        for (UUID id : productIds) {
            long now = stock.getOrDefault(id, 0L);
            out.put(id, new Level(now, now - open.getOrDefault(id, 0L)));
        }
        return out;
    }
}
