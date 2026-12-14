package com.marianciuc.nexifly.inventory.saga;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.inventory.common.JsonText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Consumer of {@code inventory-commands} (group {@code inventory}). Dispatches strictly by envelope
 * {@code eventType}; unknown types are ignored. Replaces the old consumer that reacted to any message carrying
 * {@code items} (finding F-12). Exactly-once effect via {@link IdempotentConsumer} (eventId) plus natural keys
 * inside {@link ReservationService} (orderId, shipmentId).
 */
@Component
public class InventoryCommandListener {

    static final String GROUP = "inventory";
    private static final Logger log = LoggerFactory.getLogger(InventoryCommandListener.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Envelope(UUID eventId, String eventType, UUID tenantId, JsonNode payload) {
    }

    private final ReservationService service;
    private final IdempotentConsumer idempotent;

    public InventoryCommandListener(ReservationService service, IdempotentConsumer idempotent) {
        this.service = service;
        this.idempotent = idempotent;
    }

    @KafkaListener(topics = "${inventory.topics.commands:inventory-commands}", groupId = GROUP)
    public void onMessage(String message) {
        Envelope env;
        try {
            env = JsonText.mapper().readValue(message, Envelope.class);
        } catch (RuntimeException e) {
            log.warn("Skipping unparseable inventory command: {}", e.getMessage());
            return;
        }
        if (env.eventId() == null || env.eventType() == null || env.payload() == null) {
            log.warn("Skipping inventory command without eventId/eventType/payload");
            return;
        }
        handle(env);
    }

    void handle(Envelope env) {
        Runnable action = switch (env.eventType()) {
            case "ReserveStock" -> () -> service.reserve(read(env, SagaCommands.ReserveStock.class));
            case "ConfirmReservation" -> () -> service.confirm(read(env, SagaCommands.ConfirmReservation.class));
            case "ConsumeStock" -> () -> service.consume(read(env, SagaCommands.ConsumeStock.class));
            case "ReleaseReservation" -> () -> service.release(read(env, SagaCommands.ReleaseReservation.class));
            default -> null;
        };
        if (action == null) {
            log.debug("Ignoring eventType {} on inventory-commands", env.eventType());
            return;
        }
        boolean ran = idempotent.runOnce(env.eventId(), GROUP, action);
        log.info("{} {} ({})", env.eventType(), env.eventId(), ran ? "processed" : "duplicate");
    }

    private static <T> T read(Envelope env, Class<T> type) {
        return JsonText.mapper().treeToValue(env.payload(), type);
    }
}
