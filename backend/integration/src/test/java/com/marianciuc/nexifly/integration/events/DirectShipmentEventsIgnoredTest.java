package com.marianciuc.nexifly.integration.events;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookService;

import tools.jackson.databind.json.JsonMapper;

/** WS-6 §5.10: shipments of kind DIRECT (a partner's own sales) create no webhook delivery. */
class DirectShipmentEventsIgnoredTest {

    final WebhookService webhooks = mock(WebhookService.class);
    final WebhookRepository webhookRepository = mock(WebhookRepository.class);
    final ConnectionRepository connections = mock(ConnectionRepository.class);
    final OrderPartyRepository parties = mock(OrderPartyRepository.class);
    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final JsonMapper json = JsonMapper.builder().build();
    final DomainEventListener listener = new DomainEventListener(idempotent,
            new DomainEventHandler(webhooks, webhookRepository, connections, parties, json, Clock.systemUTC()), json);

    static final String PARTNER = "00000000-0000-0000-0000-000000000030";

    static final String PAYLOAD = """
            {"orderId":null,"shipmentId":"11111111-1111-1111-1111-111111111111","shipmentNumber":"DW/2026/12/0001",
             "kind":"DIRECT","carrierCompanyId":"%s","carrierKind":"PARTNER",
             "salesOrderId":"44444444-4444-4444-4444-444444444444","salesOrderNumber":"ZS/2026/12/0001",
             "buyerCompanyId":"22222222-2222-2222-2222-222222222222","sellerCompanyId":"%s","inFull":true}"""
            .formatted(PARTNER, PARTNER);

    static final List<String> TYPES = List.of("ShipmentPlanned", "ShipmentPickedUp", "ShipmentDelivered",
            "ShipmentDeliveryFailed", "ShipmentCancelled");

    static String envelope(String type, String payload) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z",
                 "producer":"logistic-service","aggregateType":"Shipment","aggregateId":"%s",
                 "tenantId":"%s","payload":%s}""".formatted(UUID.randomUUID(), type, UUID.randomUUID(), PARTNER, payload);
    }

    @Test
    void directShipmentEventsIgnored() {
        when(idempotent.runOnce(any(), any(), any())).thenAnswer(i -> {
            ((Runnable) i.getArgument(2)).run();
            return true;
        });
        for (String type : TYPES) {
            assertThatCode(() -> listener.onEvent(envelope(type, PAYLOAD))).as(type).doesNotThrowAnyException();
        }
        verifyNoInteractions(webhooks, webhookRepository, connections, parties);
    }
}
