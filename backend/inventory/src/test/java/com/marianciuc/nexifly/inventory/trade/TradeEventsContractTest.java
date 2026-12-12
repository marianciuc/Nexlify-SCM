package com.marianciuc.nexifly.inventory.trade;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

/**
 * Unit checks of the contract validator itself and of the schema of the two direct trade events; the payloads produced
 * by the real services are validated in {@code SalesDocumentListenerIT} / {@code PurchaseDocumentListenerIT} through
 * {@link TradeEventSchema} (they need the database and the document services).
 */
class TradeEventsContractTest {

    private final ObjectMapper json = new ObjectMapper();
    private static final String SALE = """
            {"salesOrderId":"11111111-1111-1111-1111-111111111111","salesOrderNumber":"ZS/2026/12/0001",
             "counterpartyId":"22222222-2222-2222-2222-222222222222","companyId":"33333333-3333-3333-3333-333333333333",
             "warehouseId":"44444444-4444-4444-4444-444444444444","documentId":"55555555-5555-5555-5555-555555555555",
             "documentNumber":"WZ/WAW1/2026/12/0001","reversal":false,"postedAt":"2026-12-07T10:00:00Z",
             "lines":[{"productId":"66666666-6666-6666-6666-666666666666","quantity":4,"revenueNet":"28.00","costNet":null}]}""";

    @Test
    void schemaDeclaresBothEventsAndAcceptsAnUnknownCostAsNull() throws Exception {
        TradeEventSchema schema = TradeEventSchema.load();
        assertThat(schema.declares(TradeEvents.DIRECT_SALE_ISSUED)).isTrue();
        assertThat(schema.declares(TradeEvents.DIRECT_PURCHASE_RECEIVED)).isTrue();
        assertThat(schema.validate(TradeEvents.DIRECT_SALE_ISSUED, json.readTree(SALE))).isEmpty();
    }

    @Test
    void validatorRejectsMissingKeysAndWrongTypes() throws Exception {
        TradeEventSchema schema = TradeEventSchema.load();
        assertThat(schema.validate(TradeEvents.DIRECT_SALE_ISSUED, json.readTree(SALE.replace("\"reversal\":false,", ""))))
                .anyMatch(e -> e.contains("reversal"));
        assertThat(schema.validate(TradeEvents.DIRECT_SALE_ISSUED, json.readTree(SALE.replace("\"quantity\":4", "\"quantity\":\"4\""))))
                .isNotEmpty();
        assertThat(schema.validate(TradeEvents.DIRECT_SALE_ISSUED, json.readTree(SALE.replace("\"28.00\"", "28.00"))))
                .isNotEmpty();
        assertThat(schema.validate(TradeEvents.DIRECT_PURCHASE_RECEIVED, json.readTree(SALE))).isNotEmpty();
        assertThat(schema.validate(TradeEvents.DIRECT_SALE_ISSUED, json.readTree(SALE.replace("\"revenueNet\":\"28.00\",", ""))))
                .anyMatch(e -> e.contains("revenueNet"));
    }

    private static final String PURCHASE = """
            {"purchaseOrderId":"11111111-1111-1111-1111-111111111111","purchaseOrderNumber":"ZZ/2026/12/0001",
             "counterpartyId":"22222222-2222-2222-2222-222222222222","companyId":"33333333-3333-3333-3333-333333333333",
             "warehouseId":"44444444-4444-4444-4444-444444444444","documentId":"55555555-5555-5555-5555-555555555555",
             "documentNumber":"PZ/WAW1/2026/12/0001","reversal":false,"postedAt":"2026-12-07T10:00:00Z",
             "lines":[{"productId":"66666666-6666-6666-6666-666666666666","quantity":4,"amountNet":"28.00"}]}""";

    @Test
    void newFieldsAreValidAndOptional() throws Exception {
        TradeEventSchema schema = TradeEventSchema.load();
        String named = SALE.replace("\"reversal\":false,", "\"counterpartyName\":\"Hurtownia Północ\",\"reversal\":false,");
        assertThat(schema.validate(TradeEvents.DIRECT_SALE_ISSUED, json.readTree(named))).isEmpty();
        assertThat(schema.validate(TradeEvents.DIRECT_SALE_ISSUED, json.readTree(SALE))).isEmpty();
        assertThat(schema.validate(TradeEvents.DIRECT_PURCHASE_RECEIVED, json.readTree(PURCHASE))).isEmpty();

        String full = PURCHASE.replace("\"reversal\":false,", "\"counterpartyName\":\"Hurtownia Północ\","
                + "\"purchaseOrderDate\":\"2026-11-12\",\"purchaseOrderSentAt\":\"2026-11-13T09:00:00Z\","
                + "\"expectedDate\":\"2026-11-20\",\"reversal\":false,");
        assertThat(schema.validate(TradeEvents.DIRECT_PURCHASE_RECEIVED, json.readTree(full))).isEmpty();
        String nulls = full.replace("\"purchaseOrderSentAt\":\"2026-11-13T09:00:00Z\"", "\"purchaseOrderSentAt\":null")
                .replace("\"expectedDate\":\"2026-11-20\"", "\"expectedDate\":null");
        assertThat(schema.validate(TradeEvents.DIRECT_PURCHASE_RECEIVED, json.readTree(nulls))).isEmpty();
        String badDate = full.replace("\"purchaseOrderDate\":\"2026-11-12\"", "\"purchaseOrderDate\":5");
        assertThat(schema.validate(TradeEvents.DIRECT_PURCHASE_RECEIVED, json.readTree(badDate))).isNotEmpty();
    }

    @Test
    void orderRefFactories() {
        TradeEvents.OrderRef sale = TradeEvents.OrderRef.sale("ZS/1", "Acme");
        assertThat(sale.number()).isEqualTo("ZS/1");
        assertThat(sale.counterpartyName()).isEqualTo("Acme");
        assertThat(sale.orderDate()).isNull();
        java.time.LocalDate d = java.time.LocalDate.of(2026, 11, 12);
        TradeEvents.OrderRef purchase = TradeEvents.OrderRef.purchase("ZZ/1", "Acme", d, null, null);
        assertThat(purchase.orderDate()).isEqualTo(d);
        assertThat(purchase.sentAt()).isNull();
    }

    @Test
    void directDeliveryEventsValidate() throws Exception {
        TradeEventSchema schema = TradeEventSchema.load();
        String ids = "\"salesOrderId\":\"11111111-1111-1111-1111-111111111111\",\"number\":\"ZS/2026/12/0001\","
                + "\"companyId\":\"33333333-3333-3333-3333-333333333333\"";
        String requested = "{" + ids + ",\"warehouseId\":\"44444444-4444-4444-4444-444444444444\","
                + "\"receiverName\":\"Klient\",\"street\":\"ul. Długa 5\",\"postalCode\":\"31-147\",\"city\":\"Kraków\","
                + "\"lat\":50.06,\"lng\":19.94,\"date\":null,\"windowFrom\":\"08:00\",\"windowTo\":\"16:00\",\"note\":null,"
                + "\"lines\":[{\"productId\":\"66666666-6666-6666-6666-666666666666\",\"quantity\":4}]}";
        for (String type : new String[] {TradeEvents.DIRECT_DELIVERY_REQUESTED, TradeEvents.DIRECT_DELIVERY_READY,
                TradeEvents.DIRECT_DELIVERY_CANCELLED}) {
            assertThat(schema.declares(type)).as(type).isTrue();
        }
        assertThat(schema.validate(TradeEvents.DIRECT_DELIVERY_REQUESTED, json.readTree(requested))).isEmpty();
        assertThat(schema.validate(TradeEvents.DIRECT_DELIVERY_REQUESTED,
                json.readTree(requested.replace("\"lat\":50.06,", "")))).anyMatch(e -> e.contains("lat"));
        assertThat(schema.validate(TradeEvents.DIRECT_DELIVERY_REQUESTED,
                json.readTree(requested.replace("\"quantity\":4", "\"quantity\":\"4\"")))).isNotEmpty();
        String ready = "{" + ids + ",\"warehouseId\":\"44444444-4444-4444-4444-444444444444\"}";
        assertThat(schema.validate(TradeEvents.DIRECT_DELIVERY_READY, json.readTree(ready))).isEmpty();
        assertThat(schema.validate(TradeEvents.DIRECT_DELIVERY_READY, json.readTree("{" + ids + "}")))
                .anyMatch(e -> e.contains("warehouseId"));
        assertThat(schema.validate(TradeEvents.DIRECT_DELIVERY_CANCELLED,
                json.readTree("{" + ids + ",\"reason\":\"MODE_CHANGED\"}"))).isEmpty();
        assertThat(schema.validate(TradeEvents.DIRECT_DELIVERY_CANCELLED, json.readTree("{" + ids + "}"))).isEmpty();
        assertThat(schema.validate(TradeEvents.DIRECT_DELIVERY_CANCELLED,
                json.readTree("{" + ids + ",\"reason\":\"BORED\"}"))).isNotEmpty();
    }
}
