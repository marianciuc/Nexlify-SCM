package com.marianciuc.nexifly.analytics.projection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * WS-2 direct trade events of inventory are not projected: {@code apply} returns false and nothing is written (the
 * handler is built on a mock JDBC template, so any projection statement, e.g. into {@code stock_facts}, would show up).
 * They are projected by the {@code analytics-demand} group, see {@code DemandEventsIT}.
 */
class DirectTradeEventsIgnoredTest {

    final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    final ProjectionHandler handler = new ProjectionHandler(jdbc);
    final JsonMapper mapper = JsonMapper.builder().build();

    private JsonNode envelope(String type, String payload) {
        return mapper.readTree("""
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z",
                 "producer":"inventory-service","aggregateType":"StockDocument","aggregateId":"%s",
                 "tenantId":"%s","payload":%s}""".formatted(UUID.randomUUID(), type, UUID.randomUUID(),
                UUID.randomUUID(), payload));
    }

    @Test
    void unknownDirectSaleIssuedIsSkippedWithoutException() {
        JsonNode env = envelope("DirectSaleIssued", """
                {"salesOrderId":"11111111-1111-1111-1111-111111111111","salesOrderNumber":"ZS/2026/12/0001",
                 "counterpartyId":"22222222-2222-2222-2222-222222222222","companyId":"33333333-3333-3333-3333-333333333333",
                 "warehouseId":"44444444-4444-4444-4444-444444444444","documentId":"55555555-5555-5555-5555-555555555555",
                 "documentNumber":"WZ/WAW1/2026/12/0001","reversal":false,"postedAt":"2026-12-07T10:00:00Z",
                 "lines":[{"productId":"66666666-6666-6666-6666-666666666666","quantity":4,"revenueNet":"28.00","costNet":null}]}""");
        assertThat(handler.apply("inventory-events", env)).isFalse();
        verifyNoInteractions(jdbc);
    }

    @Test
    void unknownDirectPurchaseReceivedIsSkippedWithoutException() {
        JsonNode env = envelope("DirectPurchaseReceived", """
                {"purchaseOrderId":"11111111-1111-1111-1111-111111111111","purchaseOrderNumber":"ZZ/2026/12/0001",
                 "counterpartyId":"22222222-2222-2222-2222-222222222222","companyId":"33333333-3333-3333-3333-333333333333",
                 "warehouseId":"44444444-4444-4444-4444-444444444444","documentId":"55555555-5555-5555-5555-555555555555",
                 "documentNumber":"PZ/WAW1/2026/12/0001","reversal":true,"postedAt":"2026-12-07T10:00:00Z",
                 "lines":[{"productId":"66666666-6666-6666-6666-666666666666","quantity":-4,"amountNet":"-20.00"}]}""");
        assertThat(handler.apply("inventory-events", env)).isFalse();
        verifyNoInteractions(jdbc);
    }
}
