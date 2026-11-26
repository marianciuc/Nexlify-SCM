package com.marianciuc.nexifly.inventory.transfer;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.inventory.common.JsonText;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * logistics-events for {@code kind = TRANSFER} shipments (vault 39 §4.5, 06 §4.7): ShipmentPlanned → SCHEDULED,
 * ShipmentPickedUp → MM− (IN_TRANSIT). Receipt stays a warehouse action (SCR-314, counted quantity).
 */
@Slf4j
@Component
public class LogisticsTransferListener {

    static final String GROUP = "inventory-transfers";

    private final IdempotentConsumer idempotent;
    private final TransferService transfers;

    public LogisticsTransferListener(IdempotentConsumer idempotent, TransferService transfers) {
        this.idempotent = idempotent;
        this.transfers = transfers;
    }

    @KafkaListener(topics = "logistics-events", groupId = GROUP)
    public void onMessage(String message) {
        JsonNode envelope = JsonText.mapper().readTree(message);
        String type = text(envelope, "eventType");
        JsonNode payload = envelope.path("payload");
        if (type == null || !"TRANSFER".equals(text(payload, "kind"))) {
            return;
        }
        UUID transferId = uuid(text(payload, "transferId"));
        UUID eventId = uuid(text(envelope, "eventId"));
        if (transferId == null || eventId == null) {
            return;
        }
        idempotent.runOnce(eventId, GROUP, () -> {
            switch (type) {
                case "ShipmentPlanned" -> transfers.schedule(transferId, text(payload, "tripNo") != null
                                ? text(payload, "tripNo") : text(payload, "tripId"),
                        instant(text(payload, "pickupEta")), instant(text(payload, "deliveryEta")));
                case "ShipmentPickedUp" -> transfers.dispatch(transferId,
                        new TransferDtos.DispatchTransferInput(text(payload, "tripNo"), text(payload, "driverName"),
                                text(payload, "vehiclePlate"), text(payload, "vehicleType"), text(payload, "deliveryEta")));
                default -> log.debug("Ignoring {} for transfer {}", type, transferId);
            }
        });
    }

    static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? null : v.asString();
    }

    static UUID uuid(String raw) {
        try {
            return raw == null ? null : UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static Instant instant(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw).toInstant();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
