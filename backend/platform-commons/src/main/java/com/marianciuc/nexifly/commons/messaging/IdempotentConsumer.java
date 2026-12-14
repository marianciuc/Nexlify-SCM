package com.marianciuc.nexifly.commons.messaging;

import java.util.Objects;
import java.util.UUID;

import com.marianciuc.nexifly.commons.observability.MessagingMetrics;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Exactly-once effect for at-least-once delivery (note 06 §7): inserts {@code (eventId, consumer)} into
 * {@code processed_events} and runs the handler in the same transaction. A duplicate is a no-op; a failing
 * handler rolls back the marker, so the redelivered message is processed again.
 */
public class IdempotentConsumer {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final MessagingMetrics metrics;

    public IdempotentConsumer(JdbcTemplate jdbc, TransactionTemplate tx) {
        this(jdbc, tx, MessagingMetrics.NOOP);
    }

    public IdempotentConsumer(JdbcTemplate jdbc, TransactionTemplate tx, MessagingMetrics metrics) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.metrics = metrics == null ? MessagingMetrics.NOOP : metrics;
    }

    /** @return {@code true} when the action ran, {@code false} for a duplicate */
    public boolean runOnce(UUID eventId, String consumerGroup, Runnable action) {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(consumerGroup, "consumerGroup");
        Boolean ran;
        try {
            ran = tx.execute(status -> {
                int inserted = jdbc.update(
                        "INSERT INTO processed_events (event_id, consumer) VALUES (?, ?) ON CONFLICT DO NOTHING",
                        eventId, consumerGroup);
                if (inserted == 0) {
                    return false;
                }
                UUID previous = MessageContext.bind(eventId);
                try {
                    action.run();
                } finally {
                    MessageContext.restore(previous);
                }
                return true;
            });
        } catch (RuntimeException e) {
            metrics.consumed(consumerGroup, "failed");
            throw e;
        }
        boolean done = Boolean.TRUE.equals(ran);
        metrics.consumed(consumerGroup, done ? "processed" : "duplicate");
        return done;
    }
}
