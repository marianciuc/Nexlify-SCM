package com.marianciuc.nexifly.logistic.it;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * Logistic on a real PostgreSQL 16 (Flyway schema incl. the commons outbox / processed_events / shedlock tables) with
 * no Kafka broker: listener containers do not start and the outbox relay is off, so consumers are driven through
 * their {@code onMessage} entry points and the produced events are asserted as {@code outbox_events} rows.
 */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.bootstrap-servers=localhost:1",
        "nexlify.outbox.relay.enabled=false",
        "logistics.graphhopper.enabled=false",
        "logistics.planning.scheduler-enabled=false"})
@Tag("integration")
public abstract class LogisticIntegrationTestBase {

    protected static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    /** Plain container (the service has no testcontainers-postgresql module); started once per test JVM. */
    static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:16-alpine")
            .withEnv("POSTGRES_DB", "nexlify")
            .withEnv("POSTGRES_USER", "it")
            .withEnv("POSTGRES_PASSWORD", "it")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2)
                    .withStartupTimeout(Duration.ofMinutes(2)));

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/nexlify?currentSchema=logistic");
        r.add("spring.datasource.username", () -> "it");
        r.add("spring.datasource.password", () -> "it");
    }

    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected TransactionTemplate tx;

    /** Event types written to the outbox for an aggregate, in publish order. */
    protected List<String> outboxTypes(UUID aggregateId) {
        return jdbc.queryForList("SELECT event_type FROM outbox_events WHERE aggregate_id = ? ORDER BY seq", String.class,
                aggregateId);
    }

    protected List<Map<String, Object>> outbox(UUID aggregateId, String eventType) {
        return jdbc.queryForList("""
                SELECT aggregate_type, topic, message_key, tenant_id, payload::text AS payload
                FROM outbox_events WHERE aggregate_id = ? AND event_type = ? ORDER BY seq""", aggregateId, eventType);
    }

    protected static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }
}
