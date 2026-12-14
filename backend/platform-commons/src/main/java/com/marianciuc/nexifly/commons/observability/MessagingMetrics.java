package com.marianciuc.nexifly.commons.observability;

import java.time.Duration;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * Messaging metrics of note 20 §3 (outbox and consumers). Tags carry only bounded values (topic, consumer group,
 * result) — never event, order, company or user ids. {@link #NOOP} when the service has no {@link MeterRegistry}.
 *
 * <ul>
 *   <li>{@code outbox_published_total}, {@code outbox_failed_total} (rows that reached {@code FAILED}),
 *       {@code outbox_publish_errors_total} (failed send attempts), {@code outbox_publish_seconds}</li>
 *   <li>{@code consumer_processed_total{consumer,result=processed|duplicate|failed}},
 *       {@code idempotent_duplicates_total{consumer}}</li>
 *   <li>{@code dlt_messages_total{topic}} — source topic of a record parked in {@code <topic>.DLT}</li>
 * </ul>
 * Gauges {@code outbox_pending} / {@code outbox_oldest_pending_age_seconds} come from {@link OutboxGauges}.
 */
public class MessagingMetrics {

    public static final MessagingMetrics NOOP = new MessagingMetrics(null);

    private final MeterRegistry registry;

    protected MessagingMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public static MessagingMetrics of(MeterRegistry registry) {
        return registry == null ? NOOP : new MessagingMetrics(registry);
    }

    public void outboxPublished(Duration took) {
        if (registry == null) {
            return;
        }
        Counter.builder("outbox.published").description("Outbox events published to Kafka").register(registry)
                .increment();
        Timer.builder("outbox.publish").description("Kafka send + ack of one outbox event").register(registry)
                .record(took);
    }

    public void outboxPublishError(boolean parkedAsFailed) {
        if (registry == null) {
            return;
        }
        Counter.builder("outbox.publish.errors").description("Failed outbox send attempts").register(registry)
                .increment();
        if (parkedAsFailed) {
            Counter.builder("outbox.failed").description("Outbox events marked FAILED after max attempts")
                    .register(registry).increment();
        }
    }

    public void consumed(String consumer, String result) {
        if (registry == null) {
            return;
        }
        Counter.builder("consumer.processed").description("Messages handled by an idempotent consumer")
                .tag("consumer", consumer).tag("result", result).register(registry).increment();
        if ("duplicate".equals(result)) {
            Counter.builder("idempotent.duplicates").description("Redelivered messages ignored by eventId")
                    .tag("consumer", consumer).register(registry).increment();
        }
    }

    public void deadLettered(String sourceTopic) {
        if (registry == null) {
            return;
        }
        dltCounter(sourceTopic).increment();
    }

    /** Registers {@code dlt_messages_total{topic}} at 0, so {@code increase()} also sees the first dead letter. */
    public void registerDltTopic(String sourceTopic) {
        if (registry != null) {
            dltCounter(sourceTopic);
        }
    }

    private Counter dltCounter(String sourceTopic) {
        return Counter.builder("dlt.messages").description("Records published to <topic>.DLT after retries")
                .tag("topic", sourceTopic == null ? "unknown" : sourceTopic).register(registry);
    }
}
