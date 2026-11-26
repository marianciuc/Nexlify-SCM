package com.marianciuc.nexifly.commons.messaging;

import java.time.Instant;
import java.util.UUID;

/**
 * Event envelope v1 (glossary 27 §4, note 06 §3). Serialized as JSON with {@code StringSerializer}; the Kafka
 * key is {@code aggregateId} and the headers carry {@code eventType}, {@code eventId}, {@code correlationId}.
 */
public record EventEnvelope<T>(
        UUID eventId,
        String eventType,
        int eventVersion,
        Instant occurredAt,
        String producer,
        String aggregateType,
        UUID aggregateId,
        UUID correlationId,
        UUID causationId,
        UUID tenantId,
        T payload) {
}
