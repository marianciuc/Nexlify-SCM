package com.marianciuc.nexifly.analytics.projection;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Consumes the envelope-v1 topics of other services and projects them into analytics facts. Idempotent per
 * {@code eventId} via {@link IdempotentConsumer}; dispatch by envelope {@code eventType}.
 */
@Slf4j
@Component
public class AnalyticsEventListener {

    private final IdempotentConsumer idempotentConsumer;
    private final ProjectionHandler handler;
    private final JsonMapper mapper;
    private final String consumerGroup;

    public AnalyticsEventListener(IdempotentConsumer idempotentConsumer, ProjectionHandler handler, JsonMapper mapper,
                                  @Value("${nexlify.analytics.consumer-group:analytics-projections}") String consumerGroup) {
        this.idempotentConsumer = idempotentConsumer;
        this.handler = handler;
        this.mapper = mapper;
        this.consumerGroup = consumerGroup;
    }

    @KafkaListener(topics = "#{'${nexlify.analytics.topics}'.split(',')}",
            groupId = "${nexlify.analytics.consumer-group:analytics-projections}")
    public void onMessage(ConsumerRecord<String, String> record) {
        handle(record.topic(), record.value());
    }

    /** Visible for tests: one raw message → at most one projection update. */
    public boolean handle(String topic, String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        JsonNode envelope;
        try {
            envelope = mapper.readTree(message);
        } catch (JacksonException e) {
            log.warn("Skipping non-JSON message on {}: {}", topic, e.getOriginalMessage());
            return false;
        }
        UUID eventId = Json.uuid(envelope, "eventId");
        if (eventId == null) {
            // legacy producers without an envelope: derive a stable id from the content
            eventId = UUID.nameUUIDFromBytes(message.getBytes(StandardCharsets.UTF_8));
        }
        return idempotentConsumer.runOnce(eventId, consumerGroup, () -> handler.apply(topic, envelope));
    }
}
