package com.marianciuc.nexifly.analytics.profit;

import com.marianciuc.nexifly.analytics.projection.Json;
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
 * Feeds the profit marts (BL-52). Own consumer group with {@code auto-offset-reset: earliest}: on the first start it
 * replays the retained history of the four topics, which is the backfill for orders placed before the marts existed.
 * Idempotent per {@code (eventId, consumer)} via {@link IdempotentConsumer}.
 */
@Slf4j
@Component
public class ProfitMartListener {

    private final IdempotentConsumer idempotentConsumer;
    private final ProfitMartProjector projector;
    private final JsonMapper mapper;
    private final String consumerGroup;

    public ProfitMartListener(IdempotentConsumer idempotentConsumer, ProfitMartProjector projector, JsonMapper mapper,
                              @Value("${nexlify.analytics.profit.consumer-group:analytics-profit-marts}") String consumerGroup) {
        this.idempotentConsumer = idempotentConsumer;
        this.projector = projector;
        this.mapper = mapper;
        this.consumerGroup = consumerGroup;
    }

    @KafkaListener(topics = "#{'${nexlify.analytics.profit.topics}'.split(',')}",
            groupId = "${nexlify.analytics.profit.consumer-group:analytics-profit-marts}")
    public void onMessage(ConsumerRecord<String, String> record) {
        handle(record.value());
    }

    /** Visible for tests: one raw message, at most one mart update. */
    public boolean handle(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        JsonNode envelope;
        try {
            envelope = mapper.readTree(message);
        } catch (JacksonException e) {
            log.warn("Profit marts: skipping non-JSON message: {}", e.getOriginalMessage());
            return false;
        }
        UUID eventId = Json.uuid(envelope, "eventId");
        if (eventId == null) {
            eventId = UUID.nameUUIDFromBytes(message.getBytes(StandardCharsets.UTF_8));
        }
        return idempotentConsumer.runOnce(eventId, consumerGroup, () -> projector.apply(envelope));
    }
}
