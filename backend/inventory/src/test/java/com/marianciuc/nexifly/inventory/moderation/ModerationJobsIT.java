package com.marianciuc.nexifly.inventory.moderation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** T-CAT-08 (PROVISIONAL TTL → offers PAUSED) and the nightly duplicate scan. */
class ModerationJobsIT extends IntegrationTestBase {

    @Autowired
    private ProvisionalExpiryJob expiryJob;
    @Autowired
    private DuplicateService duplicates;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void expiredProvisionalProductPausesItsActiveOffers() {
        UUID master = UUID.randomUUID();
        UUID offer = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO master_products (id, name, name_normalized, gtin, brand, category_id, status, provisional_until,
                                             created_at, updated_at)
                VALUES (?, 'Wygasły produkt testowy', 'wygasly produkt testowy', NULL, 'Test', 'chemicals-cleaning',
                        'PROVISIONAL', now() - interval '1 day', now() - interval '31 days', now())
                """, master);
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', 10.00, now(), now())
                """, offer, master, AGRO, "EXP-" + offer.toString().substring(0, 8));

        assertThat(expiryJob.expire()).isGreaterThanOrEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT status FROM offers WHERE id = ?", String.class, offer))
                .isEqualTo("PAUSED");
        assertThat(jdbc.queryForObject("SELECT status FROM master_products WHERE id = ?", String.class, master))
                .isEqualTo("PROVISIONAL");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = 'OfferUpserted'", Integer.class, offer)).isEqualTo(1);
        // Nothing left to pause on the next run for this product.
        expiryJob.expire();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = 'OfferUpserted'", Integer.class, offer)).isEqualTo(1);
    }

    @Test
    void duplicateScanIsIdempotent() {
        duplicates.scan();
        assertThat(duplicates.scan()).isZero();
        Integer pending = jdbc.queryForObject("SELECT count(*) FROM duplicate_pairs WHERE status = 'PENDING'",
                Integer.class);
        assertThat(pending).isPositive();
    }
}
