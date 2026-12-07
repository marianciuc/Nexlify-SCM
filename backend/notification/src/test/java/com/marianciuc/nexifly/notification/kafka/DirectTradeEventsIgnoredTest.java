package com.marianciuc.nexifly.notification.kafka;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.notification.config.NotificationProperties;
import com.marianciuc.nexifly.notification.routing.NotificationRouter;
import com.marianciuc.nexifly.notification.service.NotificationDispatcher;
import com.marianciuc.nexifly.notification.service.RecipientService;
import com.marianciuc.nexifly.notification.service.ShipmentPartiesService;

import tools.jackson.databind.json.JsonMapper;

/**
 * WS-2 direct trade events of inventory produce no notification: the router yields no intent, so the consumer neither
 * dispatches nor claims the event in {@code processed_events}, and does not throw (an exception ends in the DLT).
 */
class DirectTradeEventsIgnoredTest {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");

    final NotificationDispatcher dispatcher = mock(NotificationDispatcher.class);
    final RecipientService recipients = mock(RecipientService.class);
    final ShipmentPartiesService shipments = mock(ShipmentPartiesService.class);
    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final DomainEventsConsumer consumer = new DomainEventsConsumer(new EnvelopeParser(JsonMapper.builder().build()),
            new NotificationRouter(new NotificationProperties(null, null, true, null, PLATFORM)), dispatcher, recipients,
            idempotent, shipments);

    private static ConsumerRecord<String, String> record(String type, String payload) {
        return new ConsumerRecord<>("inventory-events", 0, 7L, "k", """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z",
                 "producer":"inventory-service","aggregateType":"StockDocument","aggregateId":"%s","tenantId":"%s",
                 "payload":%s}""".formatted(UUID.randomUUID(), type, UUID.randomUUID(), SELLER, payload));
    }

    @Test
    void unknownDirectSaleIssuedIsSkippedWithoutException() {
        ConsumerRecord<String, String> rec = record("DirectSaleIssued", """
                {"salesOrderId":"11111111-1111-1111-1111-111111111111","salesOrderNumber":"ZS/2026/12/0001",
                 "counterpartyId":"22222222-2222-2222-2222-222222222222","companyId":"%s",
                 "warehouseId":"44444444-4444-4444-4444-444444444444","documentId":"55555555-5555-5555-5555-555555555555",
                 "documentNumber":"WZ/WAW1/2026/12/0001","reversal":false,"postedAt":"2026-12-07T10:00:00Z",
                 "lines":[{"productId":"66666666-6666-6666-6666-666666666666","quantity":4,"revenueNet":"28.00","costNet":null}]}"""
                .formatted(SELLER));
        assertThatCode(() -> consumer.onInventoryEvent(rec)).doesNotThrowAnyException();
        verifyNoInteractions(dispatcher, idempotent, recipients, shipments);
    }

    @Test
    void unknownDirectPurchaseReceivedIsSkippedWithoutException() {
        ConsumerRecord<String, String> rec = record("DirectPurchaseReceived", """
                {"purchaseOrderId":"11111111-1111-1111-1111-111111111111","purchaseOrderNumber":"ZZ/2026/12/0001",
                 "counterpartyId":"22222222-2222-2222-2222-222222222222","companyId":"%s",
                 "warehouseId":"44444444-4444-4444-4444-444444444444","documentId":"55555555-5555-5555-5555-555555555555",
                 "documentNumber":"PZ/WAW1/2026/12/0001","reversal":true,"postedAt":"2026-12-07T10:00:00Z",
                 "lines":[{"productId":"66666666-6666-6666-6666-666666666666","quantity":-4,"amountNet":"-20.00"}]}"""
                .formatted(SELLER));
        assertThatCode(() -> consumer.onInventoryEvent(rec)).doesNotThrowAnyException();
        verifyNoInteractions(dispatcher, idempotent, recipients, shipments);
    }
}
