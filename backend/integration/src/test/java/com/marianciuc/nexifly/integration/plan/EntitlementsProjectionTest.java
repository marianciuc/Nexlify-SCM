package com.marianciuc.nexifly.integration.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanFeature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Projection semantics against a real PostgreSQL with the integration migrations (no Spring context). */
@Tag("integration")
class EntitlementsProjectionTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;
    static EntitlementsProjection projection;
    static EntitlementsListener listener;

    static final UUID EXISTING_OWNER = UUID.randomUUID();

    @BeforeAll
    static void start() {
        POSTGRES.start();
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?")
                + "currentSchema=integration";
        DriverManagerDataSource ds = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(ds);
        // The state before this change: a company that already owns a connection, then V6 runs.
        flyway(ds).target("5").load().migrate();
        jdbc.update("""
                INSERT INTO connections (id, company_id, name, type, scopes, capabilities, key_hash, key_mask, status,
                                         rate_limit_per_minute, created_at, created_by)
                VALUES (?, ?, 'ERP', 'CSV', 'OFFERS', 'SELL', ?, 'nx_live_x', 'ACTIVE', 60, now(), 'x')
                """, UUID.randomUUID(), EXISTING_OWNER, "k".repeat(64));
        flyway(ds).load().migrate();
        projection = new EntitlementsProjection(jdbc, Clock.fixed(Instant.parse("2026-12-05T10:00:00Z"), ZoneOffset.UTC));
        IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
        when(idempotent.runOnce(any(), any(), any())).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(2)).run();
            return true;
        });
        listener = new EntitlementsListener(idempotent, projection);
    }

    private static org.flywaydb.core.api.configuration.FluentConfiguration flyway(DriverManagerDataSource ds) {
        return Flyway.configure().dataSource(ds).schemas("integration").defaultSchema("integration")
                .locations("classpath:db/migration", "classpath:db/commons");
    }

    @Test
    void unknownCompany_getsStartDefaults() {
        assertThat(projection.forCompany(UUID.randomUUID())).isEqualTo(Entitlements.startDefaults());
        assertThat(projection.forCompany(UUID.randomUUID()).has(PlanFeature.API)).isFalse();
    }

    @Test
    void event_isApplied() {
        UUID company = UUID.randomUUID();
        listener.onMessage(PlanEvents.pro(company, 1));
        Entitlements e = projection.forCompany(company);
        assertThat(e.plan()).isEqualTo(Plan.MAGAZYN_PRO);
        assertThat(e.has(PlanFeature.API)).isTrue();
    }

    @Test
    void olderVersion_doesNotOverwriteNewer() {
        UUID company = UUID.randomUUID();
        listener.onMessage(PlanEvents.pro(company, 5));
        listener.onMessage(PlanEvents.start(company, 3));

        assertThat(projection.forCompany(company).plan()).isEqualTo(Plan.MAGAZYN_PRO);
        assertThat(jdbc.queryForObject("SELECT version FROM company_entitlements WHERE company_id = ?", Long.class,
                company)).isEqualTo(5L);
        assertThat(projection.apply(new EntitlementsPayload(company, 4, "START", List.of(), List.of(), 1, 1, 50)))
                .isFalse();
        assertThat(projection.apply(new EntitlementsPayload(company, 5, "MAGAZYN", List.of(), List.of(), 3, 3, null)))
                .isTrue();
        assertThat(projection.forCompany(company).plan()).isEqualTo(Plan.MAGAZYN);
    }

    @Test
    void migration_putsExistingConnectionOwnersOnPro() {
        Entitlements e = projection.forCompany(EXISTING_OWNER);
        assertThat(e.plan()).isEqualTo(Plan.MAGAZYN_PRO);
        assertThat(e.has(PlanFeature.API)).isTrue();
        assertThat(jdbc.queryForObject("SELECT version FROM company_entitlements WHERE company_id = ?", Long.class,
                EXISTING_OWNER)).isZero();
    }

    @Test
    void garbageAndForeignEvents_areSkipped() {
        UUID company = UUID.randomUUID();
        listener.onMessage("not json");
        listener.onMessage("{\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"OrderCreated\",\"payload\":{}}");
        listener.onMessage("{\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"CompanyEntitlementsChanged\","
                + "\"payload\":{\"companyId\":\"" + company + "\",\"version\":1,\"plan\":\"NOPE\"}}");
        listener.onMessage("{\"eventType\":\"CompanyEntitlementsChanged\",\"payload\":{}}");
        listener.onMessage("{\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"CompanyEntitlementsChanged\","
                + "\"payload\":{\"version\":1,\"plan\":\"START\"}}");
        assertThat(projection.forCompany(company)).isEqualTo(Entitlements.startDefaults());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_entitlements WHERE company_id = ?", Integer.class,
                company)).isZero();
    }
}
