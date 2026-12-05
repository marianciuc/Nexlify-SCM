package com.marianciuc.nexifly.inventory.plan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class MarketOffPausesOffersIT extends IntegrationTestBase {

    /** Seeded ACTIVE master product (also used by CompanyDirectoryIT). */
    static final String MASTER = "20000000-0000-0000-0000-000000000004";

    @Autowired
    EntitlementsListener listener;
    @Autowired
    JdbcTemplate jdbc;

    private UUID offer(UUID seller, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price)
                VALUES (?, ?::uuid, ?, ?, ?, 10.00)
                """, id, MASTER, seller, "SKU-" + id.toString().substring(0, 8), status);
        return id;
    }

    private String status(UUID offer) {
        return jdbc.queryForObject("SELECT status FROM offers WHERE id = ?", String.class, offer);
    }

    private long offerUpserted(UUID offer, String status) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM outbox_events WHERE event_type = 'OfferUpserted' AND aggregate_id = ?
                  AND jsonb_path_exists(payload, '$.**.status ? (@ == $s)', jsonb_build_object('s', ?::text))
                """, Long.class, offer, status);
    }

    @Test
    void eventWithoutMarket_pausesActiveOffers_andEmitsOfferUpserted() {
        UUID seller = UUID.randomUUID();
        UUID active = offer(seller, "ACTIVE");
        UUID draft = offer(seller, "DRAFT");
        UUID other = offer(UUID.randomUUID(), "ACTIVE");

        listener.onMessage(PlanEvents.magazyn(seller, 1, List.of()));

        assertThat(status(active)).isEqualTo("PAUSED");
        assertThat(offerUpserted(active, "PAUSED")).isEqualTo(1);
        assertThat(status(draft)).isEqualTo("DRAFT");
        assertThat(status(other)).isEqualTo("ACTIVE");
    }

    @Test
    void eventWithMarket_doesNotResumePausedOffers() {
        UUID seller = UUID.randomUUID();
        UUID active = offer(seller, "ACTIVE");
        listener.onMessage(PlanEvents.start(seller, 1));
        assertThat(status(active)).isEqualTo("PAUSED");

        listener.onMessage(PlanEvents.magazyn(seller, 2, List.of("MARKET")));

        assertThat(status(active)).isEqualTo("PAUSED");
        assertThat(offerUpserted(active, "ACTIVE")).isZero();
        assertThat(offerUpserted(active, "PAUSED")).isEqualTo(1);
    }
}
