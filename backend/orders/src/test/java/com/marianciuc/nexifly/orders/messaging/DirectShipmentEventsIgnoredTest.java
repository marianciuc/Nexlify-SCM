package com.marianciuc.nexifly.orders.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.orders.directory.ProjectionHandler;
import com.marianciuc.nexifly.orders.rfq.RfqAwardService;
import com.marianciuc.nexifly.orders.saga.BlockedCompanyOrders;
import com.marianciuc.nexifly.orders.saga.OrderSagaOrchestrator;

import tools.jackson.databind.json.JsonMapper;

/** WS-6 §5.10: only shipments of kind ORDER (or without a kind, pre-WS-6) move the order saga. */
class DirectShipmentEventsIgnoredTest {

    static final List<String> SHIPMENT_EVENTS = List.of("ShipmentPlanned", "ShipmentPickedUp", "ShipmentDelivered",
            "ShipmentDeliveryFailed", "ShipmentCancelled");

    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final OrderSagaOrchestrator saga = mock(OrderSagaOrchestrator.class);
    final ProjectionHandler projections = mock(ProjectionHandler.class);
    final BlockedCompanyOrders blocked = mock(BlockedCompanyOrders.class);
    final RfqAwardService rfqAwards = mock(RfqAwardService.class);
    final SagaEventListener listener = new SagaEventListener(idempotent, saga, projections, blocked, rfqAwards,
            JsonMapper.builder().build());

    private boolean handle(String type, String kind) {
        String kindField = kind == null ? "" : "\"kind\":\"" + kind + "\",";
        return listener.handle("""
                {"eventId":"%s","eventType":"%s","tenantId":"%s","payload":{%s"orderId":"%s","shipmentId":"%s"}}"""
                .formatted(UUID.randomUUID(), type, UUID.randomUUID(), kindField, UUID.randomUUID(), UUID.randomUUID()));
    }

    @Test
    void directShipmentEventsIgnored() {
        for (String type : SHIPMENT_EVENTS) {
            assertThat(handle(type, "DIRECT")).as(type).isFalse();
        }
        verifyNoInteractions(idempotent, saga, projections, blocked, rfqAwards);
    }

    @Test
    void transferAndDirectSkipped() {
        for (String type : SHIPMENT_EVENTS) {
            assertThat(handle(type, "TRANSFER")).as(type).isFalse();
            assertThat(handle(type, "DIRECT")).as(type).isFalse();
        }
        verifyNoInteractions(idempotent, saga);
    }
}
