package com.marianciuc.nexifly.commons.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.marianciuc.nexifly.commons.money.Money;
import com.marianciuc.nexifly.commons.testapp.ContainersSupport;
import com.marianciuc.nexifly.commons.testapp.TestApplication;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** T-CMN-01 / T-CMN-03 against real Postgres 16 and Kafka 3.7 (Testcontainers). */
@SpringBootTest(classes = TestApplication.class)
class OutboxIntegrationTest extends ContainersSupport {

    @Autowired
    OutboxWriter writer;
    @Autowired
    OutboxRelay relay;
    @Autowired
    IdempotentConsumer idempotentConsumer;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager txManager;

    TransactionTemplate tx;
    final JsonMapper mapper = JsonMapper.builder().build();

    record OrderSubmitted(UUID orderId, Money goodsNet) {
    }

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(txManager);
        jdbc.update("DELETE FROM outbox_events");
    }

    @Test
    void committedEventIsPublishedOnceAsEnvelope() {
        String topic = "order-events-" + UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        UUID eventId = tx.execute(s -> writer.write("Order", orderId, topic, "OrderSubmitted", 1, tenant,
                new OrderSubmitted(orderId, Money.pln("199.9"))));

        assertThat(jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, eventId))
                .isEqualTo("PENDING");
        assertThat(relay.relayBatch()).isEqualTo(1);
        assertThat(relay.relayBatch()).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, eventId))
                .isEqualTo("SENT");

        List<ConsumerRecord<String, String>> records = consumeAll(topic);
        assertThat(records).hasSize(1);
        ConsumerRecord<String, String> record = records.getFirst();
        assertThat(record.key()).isEqualTo(orderId.toString());
        assertThat(new String(record.headers().lastHeader("eventType").value(), StandardCharsets.UTF_8))
                .isEqualTo("OrderSubmitted");

        JsonNode env = mapper.readTree(record.value());
        assertThat(env.get("eventId").asString()).isEqualTo(eventId.toString());
        assertThat(env.get("eventType").asString()).isEqualTo("OrderSubmitted");
        assertThat(env.get("eventVersion").asInt()).isEqualTo(1);
        assertThat(env.get("producer").asString()).isEqualTo("commons-test");
        assertThat(env.get("tenantId").asString()).isEqualTo(tenant.toString());
        assertThat(env.get("correlationId").asString()).isNotBlank();
        assertThat(env.get("occurredAt").asString()).endsWith("Z");
        assertThat(env.get("payload").get("goodsNet").get("amount").asString()).isEqualTo("199.90");
        assertThat(new String(record.headers().lastHeader("correlationId").value(), StandardCharsets.UTF_8))
                .isEqualTo(env.get("correlationId").asString());
    }

    @Test
    void rolledBackTransactionLeavesNoEvent() {
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            writer.write("Order", UUID.randomUUID(), "order-events", "OrderSubmitted", Map.of("x", 1));
            throw new IllegalStateException("business failure");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class)).isZero();
    }

    @Test
    void writeOutsideTransactionIsRejected() {
        assertThatThrownBy(() -> writer.write("Order", UUID.randomUUID(), "order-events", "OrderSubmitted", Map.of()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void eventsArePublishedInWriteOrder() {
        String topic = "order-events-" + UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            for (int i = 0; i < 5; i++) {
                writer.write("Order", orderId, topic, "OrderStatusChanged", Map.of("n", i));
            }
        });
        assertThat(relay.relayBatch()).isEqualTo(5);
        List<Integer> order = consumeAll(topic).stream()
                .map(r -> mapper.readTree(r.value()).get("payload").get("n").asInt())
                .toList();
        assertThat(order).containsExactly(0, 1, 2, 3, 4);
    }

    @Test
    void duplicateEventIdHasSingleEffect() {
        UUID eventId = UUID.randomUUID();
        AtomicInteger effects = new AtomicInteger();

        assertThat(idempotentConsumer.runOnce(eventId, "orders-saga", effects::incrementAndGet)).isTrue();
        assertThat(idempotentConsumer.runOnce(eventId, "orders-saga", effects::incrementAndGet)).isFalse();
        assertThat(idempotentConsumer.runOnce(eventId, "analytics", effects::incrementAndGet)).isTrue();
        assertThat(effects).hasValue(2);
    }

    @Test
    void failedHandlerDoesNotMarkEventProcessed() {
        UUID eventId = UUID.randomUUID();
        assertThatThrownBy(() -> idempotentConsumer.runOnce(eventId, "orders-saga", () -> {
            throw new IllegalStateException("handler failed");
        })).isInstanceOf(IllegalStateException.class);

        AtomicInteger effects = new AtomicInteger();
        assertThat(idempotentConsumer.runOnce(eventId, "orders-saga", effects::incrementAndGet)).isTrue();
        assertThat(effects).hasValue(1);
    }

    @Test
    void eventsWrittenByHandlerCarryCausationId() {
        UUID incoming = UUID.randomUUID();
        AtomicInteger dummy = new AtomicInteger();
        idempotentConsumer.runOnce(incoming, "orders-saga", () -> {
            writer.write("Order", UUID.randomUUID(), "order-events", "OrderStatusChanged", Map.of("n", dummy.get()));
        });
        String causation = jdbc.queryForObject("SELECT payload->>'causationId' FROM outbox_events", String.class);
        assertThat(causation).isEqualTo(incoming.toString());
    }

    private List<ConsumerRecord<String, String>> consumeAll(String topic) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> out = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 15_000;
            int emptyPollsAfterData = 0;
            while (System.currentTimeMillis() < deadline && emptyPollsAfterData < 2) {
                var polled = consumer.poll(Duration.ofMillis(500));
                polled.forEach(out::add);
                if (!out.isEmpty() && polled.isEmpty()) {
                    emptyPollsAfterData++;
                }
            }
        }
        return out;
    }
}
