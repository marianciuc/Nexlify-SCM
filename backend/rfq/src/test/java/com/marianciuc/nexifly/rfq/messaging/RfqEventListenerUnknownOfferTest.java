package com.marianciuc.nexifly.rfq.messaging;

import static org.assertj.core.api.Assertions.assertThat;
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
 * Stock events of a company product without an offer carry ids no {@code OfferUpserted} announced. The rfq listener
 * allow-lists its event types, so they are ignored: it returns normally (an exception would end in the DLT) and
 * touches neither the idempotency marker nor a store.
 */
class RfqEventListenerUnknownOfferTest {

    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final RfqStore store = mock(RfqStore.class);
    final DirectoryStore directory = mock(DirectoryStore.class);
    final RfqEventListener listener = new RfqEventListener(idempotent,
            new RfqProjections(store, directory, Clock.systemUTC()), JsonMapper.builder().build(), "rfq");

    private static String envelope(String type, String payload) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"tenantId":"%s","payload":%s}"""
                .formatted(UUID.randomUUID(), type, UUID.randomUUID(), payload);
    }

    @Test
    void stockAndProductEventsOfAnUnpublishedProductAreIgnored() {
        UUID product = UUID.randomUUID();
        UUID company = UUID.randomUUID();
        UUID warehouse = UUID.randomUUID();
        UUID doc = UUID.randomUUID();
        String[] messages = {
                envelope("StockReceived", """
                        {"warehouseId":"%s","productId":"%s","offerId":"%s","batchNumber":"B1","qty":12,
                         "expiryDate":null,"documentId":"%s","unitCostNet":"4.50"}""".formatted(warehouse, product, product, doc)),
                envelope("StockConsumed", """
                        {"reservationId":"%s","wzNumber":"WZ/1","movements":[{"offerId":"%s","batchNumber":"B1","qty":2,
                         "unitCostNet":"4.50"}],"cogsNet":"9.00"}""".formatted(UUID.randomUUID(), product)),
                envelope("StockLevelLow", """
                        {"productId":"%s","offerId":"%s","sku":"SKU-1","warehouseId":"%s","available":3,"reorderPoint":5,
                         "sellerCompanyId":"%s","notify":["WAREHOUSE"]}""".formatted(product, product, warehouse, company)),
                envelope("CostAdjusted", """
                        {"documentId":"%s","offerId":"%s","batchNumber":"B1","consumedQty":2,"cogsAdjustmentNet":"0.20",
                         "orderShares":[]}""".formatted(doc, product)),
                envelope("StockAdjusted", """
                        {"documentId":"%s","type":"RW","warehouseId":"%s","lines":[{"offerId":"%s","qty":-1}],
                         "valueNet":"4.50"}""".formatted(doc, warehouse, product)),
                envelope("ProductUpserted", """
                        {"productId":"%s","companyId":"%s","sku":"SKU-1","name":"Klej","gtin":null,"baseUnit":"szt",
                         "vatRate":"23","groupName":null,"brand":null,"status":"ACTIVE","published":false}"""
                        .formatted(product, company)),
        };
        for (String message : messages) {
            assertThat(listener.handle(message)).isFalse();
        }
        verifyNoInteractions(idempotent, store, directory);
    }
}
