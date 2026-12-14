package com.marianciuc.nexifly.logistic.messaging;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ProductLoadProfileRepository;
import com.marianciuc.nexifly.logistic.shipment.ShipmentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * WS-2 direct trade events of inventory change nothing in logistics: the listener runs its handler (the dedupe mock
 * runs it), takes the default branch and touches no repository and no shipment.
 */
class DirectTradeEventsIgnoredTest {

    final Json json = new Json(JsonMapper.builder().build());
    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final PickupPointRepository pickupPoints = mock(PickupPointRepository.class);
    final ProductLoadProfileRepository profiles = mock(ProductLoadProfileRepository.class);
    final ShipmentService shipments = mock(ShipmentService.class);
    final InventoryEventsListener listener = new InventoryEventsListener(idempotent, pickupPoints, profiles, shipments,
            json, Clock.fixed(Instant.parse("2026-12-07T08:00:00Z"), ZoneOffset.UTC));

    @BeforeEach
    void runsTheHandler() {
        when(idempotent.runOnce(any(), anyString(), any())).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(2)).run();
            return true;
        });
    }

    private String envelope(String type, Map<String, Object> payload) {
        Map<String, Object> env = new java.util.LinkedHashMap<>();
        env.put("eventId", UUID.randomUUID().toString());
        env.put("eventType", type);
        env.put("eventVersion", 1);
        env.put("occurredAt", "2026-12-07T10:00:00Z");
        env.put("producer", "inventory-service");
        env.put("aggregateType", "StockDocument");
        env.put("aggregateId", UUID.randomUUID().toString());
        env.put("tenantId", UUID.randomUUID().toString());
        env.put("payload", payload);
        return json.write(env);
    }

    private Map<String, Object> common(String orderKey, String orderNumberKey, String orderNumber, boolean reversal,
                                       Map<String, Object> line) {
        Map<String, Object> p = new java.util.LinkedHashMap<>();
        p.put(orderKey, UUID.randomUUID().toString());
        p.put(orderNumberKey, orderNumber);
        p.put("counterpartyId", UUID.randomUUID().toString());
        p.put("companyId", UUID.randomUUID().toString());
        p.put("warehouseId", UUID.randomUUID().toString());
        p.put("documentId", UUID.randomUUID().toString());
        p.put("documentNumber", "DOC/2026/12/0001");
        p.put("reversal", reversal);
        p.put("postedAt", "2026-12-07T10:00:00Z");
        p.put("lines", List.of(line));
        return p;
    }

    @Test
    void unknownDirectSaleIssuedIsSkippedWithoutException() {
        Map<String, Object> line = new java.util.LinkedHashMap<>();
        line.put("productId", UUID.randomUUID().toString());
        line.put("quantity", 4);
        line.put("revenueNet", "28.00");
        line.put("costNet", null);
        String message = envelope("DirectSaleIssued", common("salesOrderId", "salesOrderNumber", "ZS/2026/12/0001", false, line));
        assertThatCode(() -> listener.onMessage(message)).doesNotThrowAnyException();
        verify(idempotent, times(1)).runOnce(any(), anyString(), any());
        verifyNoInteractions(pickupPoints, profiles, shipments);
    }

    @Test
    void unknownDirectPurchaseReceivedIsSkippedWithoutException() {
        Map<String, Object> line = Map.of("productId", UUID.randomUUID().toString(), "quantity", -4, "amountNet", "-20.00");
        String message = envelope("DirectPurchaseReceived",
                common("purchaseOrderId", "purchaseOrderNumber", "ZZ/2026/12/0001", true, line));
        assertThatCode(() -> listener.onMessage(message)).doesNotThrowAnyException();
        verify(idempotent, times(1)).runOnce(any(), anyString(), any());
        verifyNoInteractions(pickupPoints, profiles, shipments);
    }
}
