package com.marianciuc.nexifly.inventory.plan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class MarketOffPausesOffersIT extends IntegrationTestBase {

    @Autowired
    EntitlementsListener listener;
    @Autowired
    JdbcTemplate jdbc;

    private UUID master;

    private UUID offer(UUID seller, String status) {
        if (master == null) {
            master = PlanTestOffers.master(jdbc);
        }
        return PlanTestOffers.offer(jdbc, master, seller, status);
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
