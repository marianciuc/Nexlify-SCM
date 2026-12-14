package com.marianciuc.nexifly.logistic.messaging;

import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.config.LogisticsConfig;
import com.marianciuc.nexifly.logistic.shipment.ShipmentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Saga participant: {@code logistics-commands} from orders (docs/contracts/events/logistics-commands.md), envelope v1,
 * dispatched by {@code eventType}, exactly-once effect via {@link IdempotentConsumer} (group {@code logistic}).
 * Replies go to {@code logistics-events} through the outbox in the same transaction.
 */
@Component
public class LogisticsCommandsListener {

    static final String GROUP = "logistic";
    private static final Logger log = LoggerFactory.getLogger(LogisticsCommandsListener.class);

    private final IdempotentConsumer idempotent;
    private final ShipmentService shipments;
    private final Json json;

    public LogisticsCommandsListener(IdempotentConsumer idempotent, ShipmentService shipments, Json json) {
        this.idempotent = idempotent;
        this.shipments = shipments;
        this.json = json;
    }

    @KafkaListener(topics = LogisticsConfig.COMMANDS_TOPIC, groupId = GROUP)
    public void onMessage(String message) {
        JsonNode envelope = json.tree(message);
        String eventType = envelope.path("eventType").asString("");
        UUID eventId = UUID.fromString(envelope.path("eventId").asString());
        JsonNode payload = envelope.path("payload");
        idempotent.runOnce(eventId, GROUP, () -> handle(eventType, payload));
    }

    void handle(String eventType, JsonNode payload) {
        switch (eventType) {
            case "CreateShipments" -> shipments.createShipments(payload);
            case "CancelShipments" -> shipments.cancelShipments(UUID.fromString(payload.path("orderId").asString()),
                    payload.path("reason").asString("ORDER_CANCELLED"));
            default -> log.debug("Ignoring {} on {}", eventType, LogisticsConfig.COMMANDS_TOPIC);
        }
    }
}
