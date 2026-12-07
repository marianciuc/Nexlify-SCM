package com.marianciuc.nexifly.rfq.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.rfq.store.DirectoryStore;
import com.marianciuc.nexifly.rfq.store.RfqStore;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * WS-2 direct trade events of inventory are not on the allow-list of the rfq projections: {@code handles} is false,
 * the listener returns false without an exception (it would end in the DLT) and touches neither the idempotency marker
 * nor a store.
 */
class DirectTradeEventsIgnoredTest {

    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final RfqStore store = mock(RfqStore.class);
    final DirectoryStore directory = mock(DirectoryStore.class);
    final RfqProjections projections = new RfqProjections(store, directory, Clock.systemUTC());
    final RfqEventListener listener = new RfqEventListener(idempotent, projections, JsonMapper.builder().build(), "rfq");

    private static String envelope(String type, String payload) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z",
                 "producer":"inventory-service","aggregateType":"StockDocument","aggregateId":"%s","tenantId":"%s",
                 "payload":%s}""".formatted(UUID.randomUUID(), type, UUID.randomUUID(), UUID.randomUUID(), payload);
    }

    @Test
    void unknownDirectSaleIssuedIsSkippedWithoutException() {
        String message = envelope("DirectSaleIssued", """
                {"salesOrderId":"11111111-1111-1111-1111-111111111111","salesOrderNumber":"ZS/2026/12/0001",
                 "counterpartyId":"22222222-2222-2222-2222-222222222222","companyId":"33333333-3333-3333-3333-333333333333",
                 "warehouseId":"44444444-4444-4444-4444-444444444444","documentId":"55555555-5555-5555-5555-555555555555",
                 "documentNumber":"WZ/WAW1/2026/12/0001","reversal":false,"postedAt":"2026-12-07T10:00:00Z",
                 "lines":[{"productId":"66666666-6666-6666-6666-666666666666","quantity":4,"revenueNet":"28.00","costNet":null}]}""");
        assertThat(projections.handles("DirectSaleIssued")).isFalse();
        assertThatCode(() -> assertThat(listener.handle(message)).isFalse()).doesNotThrowAnyException();
        verifyNoInteractions(idempotent, store, directory);
    }

    @Test
    void unknownDirectPurchaseReceivedIsSkippedWithoutException() {
        String message = envelope("DirectPurchaseReceived", """
                {"purchaseOrderId":"11111111-1111-1111-1111-111111111111","purchaseOrderNumber":"ZZ/2026/12/0001",
                 "counterpartyId":"22222222-2222-2222-2222-222222222222","companyId":"33333333-3333-3333-3333-333333333333",
                 "warehouseId":"44444444-4444-4444-4444-444444444444","documentId":"55555555-5555-5555-5555-555555555555",
                 "documentNumber":"PZ/WAW1/2026/12/0001","reversal":true,"postedAt":"2026-12-07T10:00:00Z",
                 "lines":[{"productId":"66666666-6666-6666-6666-666666666666","quantity":-4,"amountNet":"-20.00"}]}""");
        assertThat(projections.handles("DirectPurchaseReceived")).isFalse();
        assertThatCode(() -> assertThat(listener.handle(message)).isFalse()).doesNotThrowAnyException();
        verifyNoInteractions(idempotent, store, directory);
    }
}
