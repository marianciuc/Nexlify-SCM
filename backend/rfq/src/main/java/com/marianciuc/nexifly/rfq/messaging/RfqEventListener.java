package com.marianciuc.nexifly.rfq.messaging;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

/**
 * Consumes order-, inventory-, user- and analytics-events (note 23 §8). Envelope v1, dispatch by {@code eventType},
 * exactly-once effect per {@code eventId} via {@link IdempotentConsumer}; unknown types are ignored.
 */
@Slf4j
@Component
public class RfqEventListener {

    private final IdempotentConsumer idempotentConsumer;
    private final RfqProjections projections;
    private final JsonMapper mapper;
    private final String consumerGroup;

    public RfqEventListener(IdempotentConsumer idempotentConsumer, RfqProjections projections, JsonMapper mapper,
                            @Value("${nexlify.rfq.consumer-group:rfq}") String consumerGroup) {
        this.idempotentConsumer = idempotentConsumer;
        this.projections = projections;
        this.mapper = mapper;
        this.consumerGroup = consumerGroup;
    }

    @KafkaListener(topics = "#{'${nexlify.rfq.topics}'.split(',')}", groupId = "${nexlify.rfq.consumer-group:rfq}")
    public void onMessage(ConsumerRecord<String, String> record) {
        handle(record.value());
    }

    /** @return true when the event was applied (false: duplicate, malformed or not relevant) */
    public boolean handle(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        JsonNode envelope;
        try {
            envelope = mapper.readTree(message);
        } catch (JacksonException e) {
            log.warn("Skipping non-JSON message: {}", e.getOriginalMessage());
            return false;
        }
        String type = envelope.path("eventType").asString("");
        if (!projections.handles(type)) {
            return false;
        }
        UUID eventId = RfqProjections.uuid(envelope.path("eventId"));
        if (eventId == null) {
            log.warn("Skipping {} without eventId", type);
            return false;
        }
        boolean[] applied = {false};
        idempotentConsumer.runOnce(eventId, consumerGroup, () -> applied[0] = projections.apply(type,
                envelope.path("payload")));
        return applied[0];
    }
}
