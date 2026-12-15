package com.marianciuc.nexifly.commons.messaging;

import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import com.marianciuc.nexifly.commons.observability.MessagingMetrics;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.InvalidRecordException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordBatchTooLargeException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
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
 * during lock hand-over. At-least-once: a send whose ack was lost is repeated with the same eventId.
 * <ul>
 *   <li><b>Broker or topic unavailable</b> (timeouts, authorization, anything that is not the event's fault): the event
 *       stays PENDING for as long as it takes. Its topic is paused for {@code retryBackoff}; events of other topics still
 *       go out, unless a second topic fails too, which ends the cycle.</li>
 *   <li><b>Event the broker can never accept</b> (too large, not serializable): FAILED after {@code maxAttempts}. Later
 *       events with the same topic and key wait behind it, so the order of an aggregate survives; other keys go on.
 *       {@code outbox_replay_failed()} (db/commons) puts FAILED events back in their old place.</li>
 * </ul>
 */
public class OutboxRelay implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    /** No new send starts after this; with two sends timing out the cycle still ends before {@code lockAtMostFor}. */
    private static final Duration CYCLE_BUDGET = Duration.ofSeconds(20);

    /** Topic → {@code System.nanoTime()} until which it is left alone after a failed send. */
    private final Map<String, Long> pausedTopics = new ConcurrentHashMap<>();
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
    @SchedulerLock(name = "outbox-relay", lockAtMostFor = "PT60S")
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
            long cycleStarted = System.nanoTime();
            pausedTopics.values().removeIf(until -> until - cycleStarted <= 0);
            int count = 0;
            int unreachableTopics = 0;
            Set<OrderingKey> held = new HashSet<>();
            for (Row row : nextRows()) {
                if (System.nanoTime() - cycleStarted > CYCLE_BUDGET.toNanos()) {
                    break; // the lock must outlive the cycle
                }
                if (pausedTopics.containsKey(row.topic()) || held.contains(row.orderingKey())) {
                    continue;
                }
                long started = System.nanoTime();
                try {
                    // the producer gives up after sendTimeout itself; the extra second lets its verdict arrive
                    kafka.send(toRecord(row)).get(props.sendTimeout().toMillis() + 1000, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception e) {
                    if (isEventFault(e)) {
                        countAttempt(row, e);
                        held.add(row.orderingKey());
                        continue;
                    }
                    keepPending(row, e);
                    if (++unreachableTopics > 1) {
                        break; // not one missing topic but the broker
                    }
                    continue;
                }
                jdbc.update("UPDATE outbox_events SET status = 'SENT', sent_at = now(), attempts = attempts + 1 "
                        + "WHERE id = ?", row.id());
                metrics.outboxPublished(Duration.ofNanos(System.nanoTime() - started));
                count++;
            }
            return count;
        });
        return sent == null ? 0 : sent;
    }

    private List<Row> nextRows() {
        return jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    SELECT e.id, e.topic, e.message_key, e.event_type, e.payload::text AS payload,
                           e.payload->>'correlationId' AS correlation_id, e.attempts
                    FROM outbox_events e
                    WHERE e.status = 'PENDING'
                      AND e.topic <> ALL (?)
                      AND NOT EXISTS (SELECT 1 FROM outbox_events f
                                      WHERE f.status = 'FAILED' AND f.topic = e.topic
                                        AND f.message_key = e.message_key AND f.seq < e.seq)
                    ORDER BY e.seq
                    LIMIT ?
                    FOR UPDATE OF e SKIP LOCKED
                    """);
            ps.setArray(1, con.createArrayOf("varchar", pausedTopics.keySet().toArray()));
            ps.setInt(2, props.batchSize());
            return ps;
        }, (rs, i) -> new Row(rs.getObject("id", UUID.class), rs.getString("topic"),
                rs.getString("message_key"), rs.getString("event_type"), rs.getString("payload"),
                rs.getString("correlation_id"), rs.getInt("attempts")));
    }

    private void keepPending(Row row, Exception e) {
        pausedTopics.put(row.topic(), System.nanoTime() + props.retryBackoff().toNanos());
        jdbc.update("UPDATE outbox_events SET last_error = ? WHERE id = ?", describe(e), row.id());
        metrics.outboxPublishError(false);
        log.warn("Outbox topic {} unavailable, event {} ({}) stays PENDING, next try in {}: {}", row.topic(), row.id(),
                row.eventType(), props.retryBackoff(), describe(e));
    }

    private void countAttempt(Row row, Exception e) {
        int attempts = row.attempts() + 1;
        boolean failed = attempts >= props.maxAttempts();
        jdbc.update("UPDATE outbox_events SET attempts = ?, status = ?, last_error = ? WHERE id = ?",
                attempts, failed ? "FAILED" : "PENDING", describe(e), row.id());
        metrics.outboxPublishError(failed);
        if (failed) {
            log.error("Outbox event {} ({}, key {}) FAILED after {} attempts; later events of this key wait for its "
                    + "replay: {}", row.id(), row.eventType(), row.messageKey(), attempts, describe(e));
        } else {
            log.warn("Outbox event {} ({}) rejected, attempt {}: {}", row.id(), row.eventType(), attempts, describe(e));
        }
    }

    /** Only errors caused by the event itself: repeating the send cannot help, waiting for the broker neither. */
    static boolean isEventFault(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof RecordTooLargeException || t instanceof RecordBatchTooLargeException
                    || t instanceof InvalidRecordException || t instanceof SerializationException
                    || t instanceof InvalidTopicException) {
                return true;
            }
        }
        return false;
    }

    private static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return truncate(root.getClass().getSimpleName() + ": " + root.getMessage());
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

        OrderingKey orderingKey() {
            return new OrderingKey(topic, messageKey);
        }
    }

    /** Kafka orders records per topic and key; the key is the aggregate id. */
    private record OrderingKey(String topic, String messageKey) {
    }
}
