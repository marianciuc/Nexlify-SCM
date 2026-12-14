package com.marianciuc.nexifly.logistic.messaging;

import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.shipment.ShipmentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Saga participant: dispatch by eventType, exactly-once via the idempotent consumer (group {@code logistic}). */
class LogisticsCommandsListenerTest {

    final Json json = new Json(JsonMapper.builder().build());
    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final ShipmentService shipments = mock(ShipmentService.class);
    final LogisticsCommandsListener listener = new LogisticsCommandsListener(idempotent, shipments, json);

    @BeforeEach
    void runsTheHandler() {
        when(idempotent.runOnce(any(), anyString(), any())).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(2)).run();
            return true;
        });
    }

    String envelope(UUID eventId, String type, Object payload) {
        return json.write(Map.of("eventId", eventId.toString(), "eventType", type, "payload", payload));
    }

    @Test
    void createShipmentsIsDispatchedOnceUnderTheLogisticGroup() {
        UUID eventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        listener.onMessage(envelope(eventId, "CreateShipments", Map.of("orderId", orderId.toString())));

        verify(idempotent).runOnce(eq(eventId), eq("logistic"), any());
        ArgumentCaptor<JsonNode> payload = ArgumentCaptor.forClass(JsonNode.class);
        verify(shipments).createShipments(payload.capture());
        assertThat(payload.getValue().path("orderId").asString()).isEqualTo(orderId.toString());
    }

    @Test
    void cancelShipmentsUsesTheReasonOrTheDefault() {
        UUID orderId = UUID.randomUUID();
        listener.onMessage(envelope(UUID.randomUUID(), "CancelShipments",
                Map.of("orderId", orderId.toString(), "reason", "BUYER_CANCELLED")));
        verify(shipments).cancelShipments(orderId, "BUYER_CANCELLED");

        listener.onMessage(envelope(UUID.randomUUID(), "CancelShipments", Map.of("orderId", orderId.toString())));
        verify(shipments).cancelShipments(orderId, "ORDER_CANCELLED");
    }

    @Test
    void duplicateDeliveryDoesNotRunTheHandlerAgain() {
        org.mockito.Mockito.doReturn(false).when(idempotent).runOnce(any(), anyString(), any());
        listener.onMessage(envelope(UUID.randomUUID(), "CreateShipments", Map.of("orderId", UUID.randomUUID().toString())));
        verifyNoInteractions(shipments);
    }

    @Test
    void unknownCommandIsIgnored() {
        listener.onMessage(envelope(UUID.randomUUID(), "SomethingElse", Map.of()));
        verify(idempotent).runOnce(any(), eq("logistic"), any());
        verifyNoInteractions(shipments);
    }

    @Test
    void envelopeWithoutEventIdIsRejected() {
        assertThatThrownBy(() -> listener.onMessage(json.write(Map.of("eventType", "CreateShipments"))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(idempotent, never()).runOnce(any(), anyString(), any());
    }
}
