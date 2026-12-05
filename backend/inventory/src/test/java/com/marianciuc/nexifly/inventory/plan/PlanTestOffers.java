package com.marianciuc.nexifly.inventory.plan;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Offers of ad-hoc seller companies on a master product of their own, so they never show up next to the seeded
 * offers other ITs assert on (buyer catalog, best offers).
 */
final class PlanTestOffers {

    /** Seeded ACTIVE master product whose category the test products borrow. */
    private static final String SEEDED_MASTER = "20000000-0000-0000-0000-000000000004";

    private PlanTestOffers() {
    }

    static UUID master(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO master_products (id, name, name_normalized, category_id, status)
                SELECT ?, ?, ?, category_id, 'ACTIVE' FROM master_products WHERE id = ?::uuid
                """, id, "Plan test " + id, "plan test " + id, SEEDED_MASTER);
        return id;
    }

    static UUID offer(JdbcTemplate jdbc, UUID master, UUID seller, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price)
                VALUES (?, ?, ?, ?, ?, 10.00)
                """, id, master, seller, "SKU-" + id.toString().substring(0, 8), status);
        return id;
    }
}
