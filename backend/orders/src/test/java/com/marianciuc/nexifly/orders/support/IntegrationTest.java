package com.marianciuc.nexifly.orders.support;

import org.junit.jupiter.api.Tag;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.orders.messaging.SagaEventListener;
import com.marianciuc.nexifly.orders.pricing.OfferCatalog;
import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog;

import tools.jackson.databind.json.JsonMapper;

/**
 * Spring context on a real PostgreSQL 16 (Testcontainers, Flyway migrations + commons outbox/processed_events).
 * Kafka is replaced at the topic boundary: participant replies are fed to {@link SagaEventListener#handle(String)}
 * as envelope JSON and commands are asserted in {@code outbox_events}. External HTTP (inventory) is a fake.
 */
@SpringBootTest(properties = {
        "nexlify.outbox.relay.enabled=false",
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.bootstrap-servers=localhost:1",
        "nexlify.orders.timeout-job.enabled=false",
        "nexlify.orders.logistics-quotes-enabled=false",
        "nexlify.orders.users-url=http://127.0.0.1:1",
        "nexlify.orders.http-timeout=200ms"
})
@Import(IntegrationTest.Fakes.class)
@Tag("integration")
public abstract class IntegrationTest {

    public static final Instant START = Instant.parse("2026-11-20T09:00:00Z");

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=orders");
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @TestConfiguration
    public static class Fakes {
        @Bean
        @Primary
        public MutableClock testClock() {
            return new MutableClock(START, NexlifyTime.ZONE);
        }

        @Bean
        @Primary
        public OfferCatalog fakeOfferCatalog() {
            return new FakeOfferCatalog();
        }

        @Bean
        @Primary
        public SourcingCatalog fakeSourcingCatalog() {
            return new FakeSourcingCatalog();
        }
    }

    @Autowired
    protected MutableClock clock;
    @Autowired
    protected SagaEventListener listener;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected JsonMapper json;
    @Autowired
    protected FakeSourcingCatalog sourcing;

    @BeforeEach
    void resetClock() {
        clock.set(START);
        sourcing.clear();
    }

    /** Feeds a participant event (envelope v1) to the saga consumer. */
    protected UUID emit(String eventType, Map<String, Object> payload) {
        UUID id = UUID.randomUUID();
        emitWithId(id, eventType, payload);
        return id;
    }

    protected boolean emitWithId(UUID eventId, String eventType, Map<String, Object> payload) {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("eventId", eventId);
        env.put("eventType", eventType);
        env.put("eventVersion", 1);
        env.put("occurredAt", clock.instant());
        env.put("producer", "test");
        env.put("payload", payload);
        return listener.handle(json.writeValueAsString(env));
    }

    /** Event types written to the outbox for an order, in publish order. */
    protected List<String> outbox(UUID orderId) {
        return jdbc.queryForList("SELECT topic || ':' || event_type FROM outbox_events WHERE aggregate_id = ? ORDER BY seq",
                String.class, orderId);
    }

    protected String orderStatus(UUID orderId) {
        return jdbc.queryForObject("SELECT status FROM orders.orders WHERE id = ?", String.class, orderId);
    }

    protected String sagaStep(UUID orderId) {
        return jdbc.queryForObject("SELECT step FROM orders.order_saga WHERE order_id = ?", String.class, orderId);
    }

    protected static Map<String, Object> money(String amount) {
        return Map.of("amount", amount, "currency", "PLN");
    }
}
