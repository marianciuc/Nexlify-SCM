package com.marianciuc.nexifly.users.subscription;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanFeature;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.users.TestContainers;
import com.marianciuc.nexifly.users.TestKeycloak;
import com.marianciuc.nexifly.users.TestRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * WS-0: seeded demo companies are on MAGAZYN_PRO + MARKET (plan catalogue bound from {@code nexlify.plans}), and the
 * publisher sends CompanyEntitlementsChanged once for rows whose {@code published_version < version}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class SubscriptionIT {

    static final UUID BALTYK = UUID.fromString("00000000-0000-0000-0000-000000000010");

    @Autowired
    SubscriptionService subscriptions;
    @Autowired
    EntitlementsPublisher publisher;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void seededCompanies_haveMagazynProAndMarket() {
        assertThat(jdbc.queryForObject("SELECT plan || '/' || modules FROM company_subscriptions WHERE company_id = ?",
                String.class, BALTYK)).isEqualTo("MAGAZYN_PRO/MARKET");

        Entitlements e = subscriptions.entitlements(BALTYK);
        assertThat(e.plan()).isEqualTo(Plan.MAGAZYN_PRO);
        assertThat(e.modules()).containsExactly(PlanModule.MARKET);
        assertThat(e.features()).containsExactlyInAnyOrder(PlanFeature.FORECAST, PlanFeature.BIN_LOCATIONS,
                PlanFeature.API);
        assertThat(e.maxWarehouses()).isNull();
        assertThat(e.maxUsers()).isEqualTo(10);
        assertThat(e.maxDocumentsPerMonth()).isNull();
        assertThat(subscriptions.marketEnabled(BALTYK)).isTrue();
    }

    @Test
    void publisher_emitsEventForUnpublishedRows_once() {
        // the demo rows start unpublished; reset in case another test of this context already published them
        jdbc.update("UPDATE company_subscriptions SET published_version = 0 WHERE company_id = ?", BALTYK);
        long version = jdbc.queryForObject("SELECT version FROM company_subscriptions WHERE company_id = ?",
                Long.class, BALTYK);
        int before = events();

        publisher.publishPending();

        assertThat(events()).isEqualTo(before + 1);
        assertThat(jdbc.queryForObject("SELECT published_version FROM company_subscriptions WHERE company_id = ?",
                Long.class, BALTYK)).isEqualTo(version);
        assertThat(jdbc.queryForObject("""
                SELECT payload->'payload'->>'plan' || '/' || (payload->'payload'->>'version') FROM outbox_events
                WHERE event_type = ? AND aggregate_id = ? ORDER BY seq DESC LIMIT 1
                """, String.class, EntitlementsPayload.EVENT_TYPE, BALTYK)).isEqualTo("MAGAZYN_PRO/" + version);

        publisher.publishPending();

        assertThat(events()).isEqualTo(before + 1);
    }

    private int events() {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = ? AND aggregate_id = ?",
                Integer.class, EntitlementsPayload.EVENT_TYPE, BALTYK);
    }
}
