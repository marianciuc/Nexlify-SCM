package com.marianciuc.nexifly.integration.events;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Consumer group {@code integration-outbound} (note 06 §2): domain events → outgoing webhooks. */
@Component
@ConditionalOnProperty(name = "nexlify.integration.consumer.enabled", havingValue = "true", matchIfMissing = true)
public class DomainEventListener {

    static final String GROUP = "integration-outbound";
    private static final Logger log = LoggerFactory.getLogger(DomainEventListener.class);

    private final IdempotentConsumer idempotent;
    private final DomainEventHandler handler;
    private final JsonMapper json;

    public DomainEventListener(IdempotentConsumer idempotent, DomainEventHandler handler, JsonMapper json) {
        this.idempotent = idempotent;
        this.handler = handler;
        this.json = json;
    }

    @KafkaListener(groupId = GROUP,
            topics = {"order-events", "billing-events", "logistics-events", "rfq-events", "user-events"})
    public void onEvent(String message) {
        JsonNode envelope;
        try {
            envelope = json.readTree(message);
        } catch (RuntimeException e) {
            log.warn("Skipping non-JSON message: {}", e.getMessage());
            return;
        }
        String rawId = envelope.path("eventId").asString(null);
        if (rawId == null || envelope.path("eventType").isMissingNode()) {
            log.warn("Skipping message without envelope eventId/eventType");
            return;
        }
        UUID eventId;
        try {
            eventId = UUID.fromString(rawId);
        } catch (IllegalArgumentException e) {
            log.warn("Skipping message with invalid eventId {}", rawId);
            return;
        }
        idempotent.runOnce(eventId, GROUP, () -> handler.handle(envelope));
    }
}
