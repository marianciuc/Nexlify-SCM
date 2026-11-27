package com.marianciuc.nexifly.commons.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.marianciuc.nexifly.commons.observability.MessagingMetrics;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes PENDING outbox rows to Kafka in insertion order (note 06 §5, ADR-019). Runs under the ShedLock lock
 * {@code outbox-relay}, so only one replica publishes at a time; {@code FOR UPDATE SKIP LOCKED} is the safety net
 * during lock hand-over. A failed send stops the batch to keep per-key order; after {@code maxAttempts} the row is
 * marked FAILED.
 */
public class OutboxRelay implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final KafkaTemplate<String, String> kafka;
    private final OutboxProperties props;
    private final MessagingMetrics metrics;

    public OutboxRelay(JdbcTemplate jdbc, TransactionTemplate tx, KafkaTemplate<String, String> kafka,
                       OutboxProperties props) {
        this(jdbc, tx, kafka, props, MessagingMetrics.NOOP);
    }

    public OutboxRelay(JdbcTemplate jdbc, TransactionTemplate tx, KafkaTemplate<String, String> kafka,
                       OutboxProperties props, MessagingMetrics metrics) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.kafka = kafka;
        this.props = props;
        this.metrics = metrics == null ? MessagingMetrics.NOOP : metrics;
    }

    @Scheduled(fixedDelayString = "${nexlify.outbox.relay.fixed-delay-ms:500}",
            initialDelayString = "${nexlify.outbox.relay.initial-delay-ms:5000}")
    @SchedulerLock(name = "outbox-relay", lockAtMostFor = "PT30S")
    public void scheduledRelay() {
        try {
            relayBatch();
        } catch (RuntimeException e) {
            log.warn("Outbox relay cycle failed: {}", e.getMessage());
        }
    }

    /** Publishes up to {@code batchSize} pending events; returns how many were sent. */
    public int relayBatch() {
        Integer sent = tx.execute(status -> {
            List<Row> rows = jdbc.query("""
                    SELECT id, topic, message_key, event_type, payload::text AS payload,
                           payload->>'correlationId' AS correlation_id, attempts
                    FROM outbox_events
                    WHERE status = 'PENDING'
                    ORDER BY seq
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                    """, (rs, i) -> new Row(rs.getObject("id", UUID.class), rs.getString("topic"),
                    rs.getString("message_key"), rs.getString("event_type"), rs.getString("payload"),
                    rs.getString("correlation_id"), rs.getInt("attempts")), props.batchSize());
            int count = 0;
            for (Row row : rows) {
                long started = System.nanoTime();
                try {
                    kafka.send(toRecord(row)).get(props.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
                    jdbc.update("UPDATE outbox_events SET status = 'SENT', sent_at = now(), attempts = attempts + 1 "
                            + "WHERE id = ?", row.id());
                    metrics.outboxPublished(Duration.ofNanos(System.nanoTime() - started));
                    count++;
                } catch (Exception e) {
                    if (e instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    int attempts = row.attempts() + 1;
                    String newStatus = attempts >= props.maxAttempts() ? "FAILED" : "PENDING";
                    jdbc.update("UPDATE outbox_events SET attempts = ?, status = ?, last_error = ? WHERE id = ?",
                            attempts, newStatus, truncate(String.valueOf(e.getMessage())), row.id());
                    metrics.outboxPublishError("FAILED".equals(newStatus));
                    log.warn("Outbox event {} ({}) not published, attempt {}: {}", row.id(), row.eventType(),
                            attempts, e.getMessage());
                    break; // keep per-key ordering: retry this row first next cycle
                }
            }
            return count;
        });
        return sent == null ? 0 : sent;
    }

    private static ProducerRecord<String, String> toRecord(Row row) {
        ProducerRecord<String, String> record = new ProducerRecord<>(row.topic(), row.messageKey(), row.payload());
        record.headers().add("eventType", row.eventType().getBytes(StandardCharsets.UTF_8));
        record.headers().add("eventId", row.id().toString().getBytes(StandardCharsets.UTF_8));
        if (row.correlationId() != null) {
            record.headers().add("correlationId", row.correlationId().getBytes(StandardCharsets.UTF_8));
        }
        record.headers().add("content-type", "application/json".getBytes(StandardCharsets.UTF_8));
        return record;
    }

    private static String truncate(String s) {
        return s.length() > 1000 ? s.substring(0, 1000) : s;
    }

    @Override
    public void destroy() {
        ProducerFactory<String, String> factory = kafka.getProducerFactory();
        if (factory instanceof DisposableBean disposable) {
            try {
                disposable.destroy();
            } catch (Exception e) {
                log.debug("Closing outbox producer failed", e);
            }
        }
    }

    private record Row(UUID id, String topic, String messageKey, String eventType, String payload,
                       String correlationId, int attempts) {
    }
}
