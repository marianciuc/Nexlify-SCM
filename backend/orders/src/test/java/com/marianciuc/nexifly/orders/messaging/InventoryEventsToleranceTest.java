package com.marianciuc.nexifly.orders.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.orders.directory.ProjectionHandler;
import com.marianciuc.nexifly.orders.rfq.RfqAwardService;
import com.marianciuc.nexifly.orders.saga.BlockedCompanyOrders;
import com.marianciuc.nexifly.orders.saga.OrderSagaOrchestrator;
import com.marianciuc.nexifly.orders.support.Topics;

import tools.jackson.databind.json.JsonMapper;

/**
 * WS-2 direct trade events ({@code DirectSaleIssued}, {@code DirectPurchaseReceived}) share the inventory topic with the
 * saga replies. The saga must skip them: no exception (it would end in {@code inventory-events.DLT}), no dedupe row, no
 * saga or projection call.
 */
class InventoryEventsToleranceTest {

    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final OrderSagaOrchestrator saga = mock(OrderSagaOrchestrator.class);
    final ProjectionHandler projections = mock(ProjectionHandler.class);
    final BlockedCompanyOrders blocked = mock(BlockedCompanyOrders.class);
    final RfqAwardService rfqAwards = mock(RfqAwardService.class);
    final SagaEventListener listener = new SagaEventListener(idempotent, saga, projections, blocked, rfqAwards,
            JsonMapper.builder().build());

    static String envelope(String type, String payload) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z",
                 "producer":"inventory-service","aggregateType":"StockDocument","aggregateId":"%s",
                 "tenantId":"%s","payload":%s}""".formatted(UUID.randomUUID(), type, UUID.randomUUID(),
                UUID.randomUUID(), payload);
    }

    static final String SALE = """
            {"salesOrderId":"11111111-1111-1111-1111-111111111111","salesOrderNumber":"ZS/2026/12/0001",
             "counterpartyId":"22222222-2222-2222-2222-222222222222","companyId":"33333333-3333-3333-3333-333333333333",
             "warehouseId":"44444444-4444-4444-4444-444444444444","documentId":"55555555-5555-5555-5555-555555555555",
             "documentNumber":"WZ/WAW1/2026/12/0001","reversal":false,"postedAt":"2026-12-07T10:00:00Z",
             "lines":[{"productId":"66666666-6666-6666-6666-666666666666","quantity":4,"revenueNet":"28.00","costNet":null}]}""";
    static final String PURCHASE = """
            {"purchaseOrderId":"11111111-1111-1111-1111-111111111111","purchaseOrderNumber":"ZZ/2026/12/0001",
             "counterpartyId":"22222222-2222-2222-2222-222222222222","companyId":"33333333-3333-3333-3333-333333333333",
             "warehouseId":"44444444-4444-4444-4444-444444444444","documentId":"55555555-5555-5555-5555-555555555555",
             "documentNumber":"PZ/WAW1/2026/12/0001","reversal":true,"postedAt":"2026-12-07T10:00:00Z",
             "lines":[{"productId":"66666666-6666-6666-6666-666666666666","quantity":-4,"amountNet":"-20.00"}]}""";

    @Test
    void unknownDirectSaleIssuedIsSkippedWithoutException() {
        String env = envelope("DirectSaleIssued", SALE);
        assertThat(listener.handle(env)).isFalse();
        assertThatCode(() -> listener.onInventory(new ConsumerRecord<>(Topics.INVENTORY_EVENTS, 0, 1L, "k", env)))
                .doesNotThrowAnyException();
        verifyNoInteractions(idempotent, saga, projections, blocked, rfqAwards);
    }

    @Test
    void unknownDirectPurchaseReceivedIsSkippedWithoutException() {
        String env = envelope("DirectPurchaseReceived", PURCHASE);
        assertThat(listener.handle(env)).isFalse();
        assertThatCode(() -> listener.onInventory(new ConsumerRecord<>(Topics.INVENTORY_EVENTS, 0, 1L, "k", env)))
                .doesNotThrowAnyException();
        verifyNoInteractions(idempotent, saga, projections, blocked, rfqAwards);
    }
}
