package com.marianciuc.nexifly.orders.messaging;

import static org.assertj.core.api.Assertions.assertThat;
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
 * Stock events of a company product without an offer carry ids the saga never saw. The listener must return normally
 * (any exception would end in {@code inventory-events.DLT}) and touch neither the saga nor a projection.
 */
class SagaEventListenerUnknownProductTest {

    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final OrderSagaOrchestrator saga = mock(OrderSagaOrchestrator.class);
    final ProjectionHandler projections = mock(ProjectionHandler.class);
    final BlockedCompanyOrders blocked = mock(BlockedCompanyOrders.class);
    final RfqAwardService rfqAwards = mock(RfqAwardService.class);
    final SagaEventListener listener = new SagaEventListener(idempotent, saga, projections, blocked, rfqAwards,
            JsonMapper.builder().build());

    private void send(String type, String payload) {
        listener.onInventory(new ConsumerRecord<>(Topics.INVENTORY_EVENTS, 0, 1L, "k", """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"tenantId":"%s","payload":%s}"""
                .formatted(UUID.randomUUID(), type, UUID.randomUUID(), payload)));
    }

    @Test
    void stockAndProductEventsOfAnUnpublishedProductAreIgnored() {
        UUID product = UUID.randomUUID();
        UUID company = UUID.randomUUID();
        UUID warehouse = UUID.randomUUID();
        UUID doc = UUID.randomUUID();
        send("StockReceived", """
                {"warehouseId":"%s","productId":"%s","offerId":"%s","batchNumber":"B1","qty":12,"expiryDate":null,
                 "documentId":"%s","unitCostNet":"4.50"}""".formatted(warehouse, product, product, doc));
        send("StockConsumed", """
                {"reservationId":"%s","wzNumber":"WZ/1","consumedAfterRelease":false,"movements":[{"offerId":"%s",
                 "batchNumber":"B1","qty":2,"unitCostNet":"4.50"}],"cogsNet":"9.00"}""".formatted(UUID.randomUUID(), product));
        send("StockLevelLow", """
                {"productId":"%s","offerId":"%s","sku":"SKU-1","warehouseId":"%s","available":3,"reorderPoint":5,
                 "sellerCompanyId":"%s","notify":["WAREHOUSE"]}""".formatted(product, product, warehouse, company));
        send("CostAdjusted", """
                {"documentId":"%s","offerId":"%s","batchNumber":"B1","consumedQty":2,"cogsAdjustmentNet":"0.20",
                 "orderShares":[]}""".formatted(doc, product));
        send("StockAdjusted", """
                {"documentId":"%s","type":"RW","warehouseId":"%s","lines":[{"offerId":"%s","qty":-1}],
                 "valueNet":"4.50"}""".formatted(doc, warehouse, product));
        send("ProductUpserted", """
                {"productId":"%s","companyId":"%s","sku":"SKU-1","name":"Klej","gtin":null,"baseUnit":"szt",
                 "vatRate":"23","groupName":null,"brand":null,"status":"ACTIVE","published":false}"""
                .formatted(product, company));
        assertThat(listener.handle("""
                {"eventId":"%s","eventType":"StockReceived","payload":{"offerId":"%s"}}""".formatted(UUID.randomUUID(), product)))
                .isFalse();
        verifyNoInteractions(idempotent, saga, projections, blocked, rfqAwards);
    }
}
