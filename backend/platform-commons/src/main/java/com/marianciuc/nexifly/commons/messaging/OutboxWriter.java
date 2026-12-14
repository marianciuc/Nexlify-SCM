package com.marianciuc.nexifly.commons.messaging;

import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.commons.context.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/**
 * Appends an event to {@code outbox_events} in the caller's transaction (note 06 §5). Call it from the same
 * {@code @Transactional} method that changes the aggregate; without an active transaction it throws.
 * {@link OutboxRelay} publishes the row later.
 */
public class OutboxWriter {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final String producer;

    public OutboxWriter(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock, String producer) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.clock = clock;
        this.producer = producer;
    }

    /** Version 1, tenant taken from the current principal (JWT claim {@code company_id}) when present. */
    public UUID write(String aggregateType, UUID aggregateId, String topic, String eventType, Object payload) {
        return write(aggregateType, aggregateId, topic, eventType, 1,
                TenantContext.companyId().orElse(null), payload);
    }

    /** @return the eventId (= outbox row id) */
    public UUID write(String aggregateType, UUID aggregateId, String topic, String eventType, int eventVersion,
                      UUID tenantId, Object payload) {
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(payload, "payload");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("OutboxWriter.write must run inside the business transaction");
        }
        UUID eventId = UUID.randomUUID();
        EventEnvelope<Object> envelope = new EventEnvelope<>(eventId, eventType, eventVersion, clock.instant(),
                producer, aggregateType, aggregateId, CorrelationId.currentOrNew(),
                MessageContext.causationId().orElse(null), tenantId, payload);
        String json = mapper.writeValueAsString(envelope);
        jdbc.update("""
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, topic, message_key, event_type,
                                           tenant_id, payload)
                VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
                """, eventId, aggregateType, aggregateId, topic, aggregateId.toString(), eventType, tenantId, json);
        return eventId;
    }
}
