package com.marianciuc.nexifly.analytics.logistics;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.marianciuc.nexifly.analytics.projection.AnalyticsEventListener;

/** WS-6 §5.10 / §6.5: the savings report counts the platform carrier only; V8 backfills existing runs as platform. */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "nexlify.outbox.relay.enabled=false",
        "nexlify.analytics.recompute-on-startup=false"})
@Tag("integration")
class SavingsPlatformOnlyIT {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "&currentSchema=analytics");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID PARTNER = UUID.fromString("00000000-0000-0000-0000-000000000030");

    @Autowired
    AnalyticsEventListener listener;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    LogisticsSavingsService savings;
    @Autowired
    com.marianciuc.nexifly.analytics.query.FactsDao facts;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE planning_run_facts, trip_facts, processed_events, outbox_events");
    }

    static String run(String runId, String carrierFields) {
        String payload = """
                {"planningRunId":"%s","deliveryDate":"2026-11-20","shipments":8,"trips":3,"unassigned":0,
                 "soloCostTotal":{"amount":"1000.00","currency":"PLN"},"planCostTotal":{"amount":"700.00","currency":"PLN"},
                 "savings":{"amount":"300.00","currency":"PLN"},"savingsPct":0.3,"kmTotal":600.0,"kmSolo":800.0,
                 "co2KgTotal":540.0,"co2KgSolo":720.0,"solveMillis":1200,"matrixSource":"GRAPHHOPPER"%s}"""
                .formatted(runId, carrierFields);
        return """
                {"eventId":"%s","eventType":"PlanningRunCompleted","eventVersion":1,"occurredAt":"%s","producer":"logistic",
                 "aggregateType":"PlanningRun","aggregateId":"%s","tenantId":null,"payload":%s}"""
                .formatted(UUID.randomUUID(), Instant.now(), UUID.randomUUID(), payload);
    }

    private String carrierOf(String runId) {
        return jdbc.queryForObject("SELECT carrier_company_id::text FROM planning_run_facts WHERE planning_run_id = ?",
                String.class, runId);
    }

    @Test
    void partnerRunNotInSavings() {
        listener.handle("logistics-events", run("2001", ",\"carrierCompanyId\":\"" + PLATFORM + "\",\"carrierKind\":\"PLATFORM\""));
        listener.handle("logistics-events", run("2002", ",\"carrierCompanyId\":\"" + PARTNER + "\",\"carrierKind\":\"PARTNER\""));

        assertThat(carrierOf("2002")).isEqualTo(PARTNER.toString());
        var report = savings.savings("2026-11-01", "2026-11-30", null);
        assertThat(report.totals().runs()).isEqualTo(1);
        assertThat(report.runs()).extracting(LogisticsSavingsService.RunSavings::planningRunId).containsExactly("2001");
        assertThat(report.totals().savings()).isEqualByComparingTo("300.00");
    }

    @Test
    void platformKpiRunsExcludePartnerRuns() { // feeds PlatformAnalyticsService fill / CO2 / km KPIs
        listener.handle("logistics-events", run("2011", ",\"carrierCompanyId\":\"" + PLATFORM + "\",\"carrierKind\":\"PLATFORM\""));
        listener.handle("logistics-events", run("2012", ",\"carrierCompanyId\":\"" + PARTNER + "\",\"carrierKind\":\"PARTNER\""));
        listener.handle("logistics-events", run("2013", ""));

        var rows = facts.planningRuns(java.time.LocalDate.of(2026, 11, 1), java.time.LocalDate.of(2026, 12, 1));
        assertThat(rows).hasSize(2); // platform run and the pre-WS-6 run without carrier; the partner run is left out
    }

    @Test
    void missingCarrierFieldIsPlatform() {
        listener.handle("logistics-events", run("2003", ""));
        assertThat(carrierOf("2003")).isEqualTo(PLATFORM.toString());
        assertThat(savings.savings("2026-11-01", "2026-11-30", null).totals().runs()).isEqualTo(1);
    }

    @Test
    void v8BackfillsPlatform() {
        Flyway old = Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("v8check").defaultSchema("v8check").locations("classpath:db/migration").target("7").load();
        old.migrate();
        jdbc.execute("INSERT INTO v8check.planning_run_facts (planning_run_id, delivery_date) VALUES ('900', DATE '2026-11-20')");
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("v8check").defaultSchema("v8check").locations("classpath:db/migration").load().migrate();
        assertThat(jdbc.queryForObject("SELECT carrier_company_id::text FROM v8check.planning_run_facts WHERE planning_run_id = '900'",
                String.class)).isEqualTo(PLATFORM.toString());
        // the default is dropped: a writer that forgets the carrier fails loudly instead of defaulting to platform
        assertThat(jdbc.queryForObject("SELECT column_default FROM information_schema.columns WHERE table_schema = 'v8check' "
                + "AND table_name = 'planning_run_facts' AND column_name = 'carrier_company_id'", String.class)).isNull();
    }
}
