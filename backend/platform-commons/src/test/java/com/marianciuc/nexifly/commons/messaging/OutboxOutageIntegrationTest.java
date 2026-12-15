package com.marianciuc.nexifly.commons.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import com.marianciuc.nexifly.commons.observability.OutboxGauges;
import com.marianciuc.nexifly.commons.testapp.ContainersSupport;
import com.marianciuc.nexifly.commons.testapp.TestApplication;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Outbox under a long broker outage and with an unpublishable event, against a real Kafka whose container is frozen
 * ({@code docker pause}: the port stays the same, nobody answers) and resumed. The outage is many relay cycles longer
 * than {@code max-attempts}; {@code OUTBOX_OUTAGE_SECONDS} stretches it for a manual soak run.
 */
@SpringBootTest(classes = TestApplication.class, properties = {
        "nexlify.outbox.max-attempts=3",
        "nexlify.outbox.send-timeout=300ms",
        "nexlify.outbox.retry-backoff=50ms",
        "spring.kafka.producer.properties.max.block.ms=300"})
class OutboxOutageIntegrationTest extends ContainersSupport {

    private static final int OUTAGE_SECONDS =
            Integer.parseInt(System.getenv().getOrDefault("OUTBOX_OUTAGE_SECONDS", "12"));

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
    boolean paused;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(txManager);
        jdbc.update("DELETE FROM outbox_events");
    }

    @AfterEach
    void resumeBroker() {
        if (paused) {
            KAFKA.getDockerClient().unpauseContainerCmd(KAFKA.getContainerId()).exec();
            paused = false;
        }
        jdbc.update("DELETE FROM outbox_events");
    }

    void pauseBroker() {
        KAFKA.getDockerClient().pauseContainerCmd(KAFKA.getContainerId()).exec();
        paused = true;
    }

    @Test
    @DisplayName("broker down far beyond max-attempts: nothing is parked, everything arrives in order after recovery, one effect per event")
    void longOutageLosesNothingAndKeepsOrder() {
        String topic = "outage-" + UUID.randomUUID();
        UUID orderA = UUID.randomUUID();
        UUID orderB = UUID.randomUUID();
        UUID warmUp = write(topic, orderA, "before");
        relayUntilSent(List.of(warmUp), Duration.ofSeconds(30));

        pauseBroker();
        List<UUID> a = new ArrayList<>(List.of(warmUp));
        for (int i = 0; i < 4; i++) {
            a.add(write(topic, orderA, "a" + i));
        }
        List<UUID> b = List.of(write(topic, orderB, "b0"), write(topic, orderB, "b1"));
        long until = System.nanoTime() + Duration.ofSeconds(OUTAGE_SECONDS).toNanos();
        int cycles = 0;
        while (System.nanoTime() < until || cycles < 12) {
            assertThat(relay.relayBatch()).isZero();
            cycles++;
            pause(60);
        }
        System.out.printf("outage: %d s, %d relay cycles, statuses %s%n", OUTAGE_SECONDS, cycles, statusCounts());
        assertThat(statusCounts()).as("after %d relay cycles without a broker", cycles)
                .isEqualTo(Map.of("SENT", 1L, "PENDING", 6L));

        resumeBrokerOnly();
        List<UUID> all = new ArrayList<>(a);
        all.addAll(b);
        relayUntilSent(all, Duration.ofSeconds(60));

        List<ConsumerRecord<String, String>> records = consumeAll(topic);
        System.out.printf("after recovery: %d records for %d events%n", records.size(), all.size());
        assertThat(firstSeen(records, orderA)).containsExactlyElementsOf(a);
        assertThat(firstSeen(records, orderB)).containsExactlyElementsOf(b);
        // a send that timed out may still have reached the broker: duplicates are allowed, double effects are not
        AtomicInteger effects = new AtomicInteger();
        records.forEach(r -> idempotentConsumer.runOnce(eventId(r), "outage-test", effects::incrementAndGet));
        assertThat(effects).hasValue(all.size());
    }

    @Test
    @DisplayName("an unpublishable event is parked as FAILED, later events of the same aggregate wait behind it, others flow")
    void laterEventsOfTheAggregateDoNotOvertakeAFailedOne() {
        String topic = "poison-" + UUID.randomUUID();
        UUID orderA = UUID.randomUUID();
        UUID orderB = UUID.randomUUID();
        UUID tooLarge = write(topic, orderA, "x".repeat(1_200_000)); // > max.request.size (1 MiB)
        UUID next = write(topic, orderA, "a1");
        UUID other = write(topic, orderB, "b0");

        for (int i = 0; i < 8; i++) {
            relay.relayBatch();
            pause(60);
        }

        assertThat(status(tooLarge)).isEqualTo("FAILED");
        assertThat(status(other)).isEqualTo("SENT");
        assertThat(status(next)).as("a later event of the same aggregate must not overtake the FAILED one")
                .isEqualTo("PENDING");
        assertThat(failedRowsGauge()).isEqualTo(1);

        // the cause is fixed (here: the payload), the operator replays: same eventIds, original order
        jdbc.update("UPDATE outbox_events SET payload = jsonb_set(payload, '{payload,note}', '\"fixed\"') WHERE id = ?", tooLarge);
        assertThat(replayFailed()).isEqualTo(1);
        assertThat(replayFailed()).as("nothing left to replay").isZero();
        relayUntilSent(List.of(tooLarge, next), Duration.ofSeconds(30));
        assertThat(firstSeen(consumeAll(topic), orderA)).containsExactly(tooLarge, next);
    }

    @Test
    @DisplayName("one unreachable topic does not hold up the others and its events are never parked")
    void unreachableTopicDoesNotBlockOtherTopics() {
        UUID orderA = UUID.randomUUID();
        UUID m0 = write("missing", orderA, "m0");
        UUID m1 = write("missing", orderA, "m1");
        UUID ok = write("present", orderA, "p0");
        KafkaTemplate<String, String> kafka = template(r -> "missing".equals(r.topic())
                ? CompletableFuture.failedFuture(new TimeoutException("Topic missing not present in metadata after 300 ms."))
                : CompletableFuture.completedFuture(null));
        OutboxRelay isolated = new OutboxRelay(jdbc, tx, kafka, new OutboxProperties(2, 3, Duration.ofMillis(300), Duration.ofMillis(200)));

        assertThat(isolated.relayBatch()).isZero(); // batch of 2: both rows belong to the missing topic
        assertThat(isolated.relayBatch()).as("the paused topic does not fill the batch").isEqualTo(1);
        assertThat(status(ok)).isEqualTo("SENT");
        for (int i = 0; i < 5; i++) {
            pause(220);
            isolated.relayBatch();
        }
        assertThat(List.of(status(m0), status(m1))).containsOnly("PENDING");
        assertThat(jdbc.queryForObject("SELECT last_error FROM outbox_events WHERE id = ?", String.class, m0)).contains("missing");
    }

    @Test
    @DisplayName("ack lost after the broker stored the record: sent again with the same eventId, one effect at the consumer")
    void lostAckGivesADuplicateWithTheSameEventIdAndOneEffect() {
        String topic = "lost-ack-" + UUID.randomUUID();
        UUID event = write(topic, UUID.randomUUID(), "n");
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(Map.<String, Object>of(
                "bootstrap.servers", KAFKA.getBootstrapServers()), new StringSerializer(), new StringSerializer())) {
            AtomicInteger calls = new AtomicInteger();
            KafkaTemplate<String, String> kafka = template(r -> {
                try {
                    producer.send(r).get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return calls.incrementAndGet() == 1
                        ? CompletableFuture.failedFuture(new TimeoutException("ack lost")) : CompletableFuture.completedFuture(null);
            });
            OutboxRelay lossy = new OutboxRelay(jdbc, tx, kafka, new OutboxProperties(100, 3, Duration.ofSeconds(5), Duration.ZERO));
            assertThat(lossy.relayBatch()).isZero();
            assertThat(lossy.relayBatch()).isEqualTo(1);
        }
        List<ConsumerRecord<String, String>> records = consumeAll(topic);
        assertThat(records).hasSize(2).allSatisfy(r -> assertThat(eventId(r)).isEqualTo(event));
        AtomicInteger effects = new AtomicInteger();
        records.forEach(r -> idempotentConsumer.runOnce(eventId(r), "lost-ack-test", effects::incrementAndGet));
        assertThat(effects).hasValue(1);
    }

    // ------------------------------------------------------------------------------------------ helpers

    @SuppressWarnings("unchecked")
    static KafkaTemplate<String, String> template(
            Function<ProducerRecord<String, String>, CompletableFuture<SendResult<String, String>>> send) {
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(i -> send.apply(i.getArgument(0)));
        return kafka;
    }

    int replayFailed() {
        return jdbc.queryForObject("SELECT outbox_replay_failed()", Integer.class);
    }

    double failedRowsGauge() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new OutboxGauges(jdbc, Clock.systemUTC()).bindTo(registry);
        return registry.get("outbox.failed.rows").gauge().value();
    }

    void resumeBrokerOnly() {
        KAFKA.getDockerClient().unpauseContainerCmd(KAFKA.getContainerId()).exec();
        paused = false;
    }

    UUID write(String topic, UUID aggregate, String note) {
        return tx.execute(s -> writer.write("Order", aggregate, topic, "OrderStatusChanged", Map.of("note", note)));
    }

    String status(UUID id) {
        return jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, id);
    }

    Map<String, Long> statusCounts() {
        Map<String, Long> out = new java.util.HashMap<>();
        jdbc.query("SELECT status, count(*) AS n FROM outbox_events GROUP BY status",
                rs -> { out.put(rs.getString("status"), rs.getLong("n")); });
        return out;
    }

    void relayUntilSent(List<UUID> ids, Duration timeout) {
        long until = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < until && !ids.stream().allMatch(id -> "SENT".equals(status(id)))) {
            relay.relayBatch();
            pause(60);
        }
        assertThat(ids).allSatisfy(id -> assertThat(status(id)).isEqualTo("SENT"));
    }

    static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static UUID eventId(ConsumerRecord<String, String> r) {
        return UUID.fromString(new String(r.headers().lastHeader("eventId").value(), StandardCharsets.UTF_8));
    }

    static List<UUID> firstSeen(List<ConsumerRecord<String, String>> records, UUID key) {
        LinkedHashSet<UUID> ids = new LinkedHashSet<>();
        records.stream().filter(r -> key.toString().equals(r.key())).forEach(r -> ids.add(eventId(r)));
        return List.copyOf(ids);
    }

    static List<ConsumerRecord<String, String>> consumeAll(String topic) {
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
            while (System.currentTimeMillis() < deadline && emptyPollsAfterData < 3) {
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
