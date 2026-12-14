package com.marianciuc.nexifly.orders.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.DisputeEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderAllocationEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderLineEn;

import tools.jackson.databind.json.JsonMapper;

/**
 * Payload contract of the saga messages for sparse orders (note 06 §1.6: optional fields are null, never missing
 * or failing): blank names, missing geo, no preferred allocation, allocations without an order line, no dispute.
 */
class SagaMessagesTest {

    static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");

    OutboxWriter outbox;
    SagaMessages messages;
    OrderEn order;

    @BeforeEach
    void setUp() {
        outbox = mock(OutboxWriter.class);
        messages = new SagaMessages(outbox, Clock.fixed(NOW, ZoneOffset.UTC), JsonMapper.builder().build());
        order = SagaTestOrders.order(OrderStatus.SUBMITTED, NOW);
        order.setBuyerName("Jan Rolnik");
        order.setGoodsNet(new BigDecimal("800.00"));
        order.setDeliveryPriceNet(new BigDecimal("100.00"));
        order.setVatAmount(new BigDecimal("100.00"));
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> written(String type) {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).write(eq(SagaMessages.AGGREGATE), eq(order.getId()), any(), eq(type), anyInt(), any(),
                payload.capture());
        return (Map<String, Object>) payload.getValue();
    }

    OrderLineEn line(String offerId, String master, String gtin, BigDecimal unitCost) {
        OrderLineEn l = new OrderLineEn();
        l.setOfferId(offerId);
        l.setMasterProductId(master);
        l.setGtin(gtin);
        l.setProductName("NPK " + offerId);
        l.setQuantity(2);
        l.setUnitPriceNet(new BigDecimal("10.00"));
        l.setLineNet(new BigDecimal("20.00"));
        l.setCommissionRatePct(new BigDecimal("2.5"));
        l.setUnitCostEstimate(unitCost);
        order.addLine(l);
        return l;
    }

    @Test
    @DisplayName("OrderSubmitted: blank legal name falls back to the buyer name; null amounts stay null")
    void submittedFallsBackToBuyerName() {
        order.setBuyerLegalName("  ");
        line("offer-1", "", null, null);

        messages.orderSubmitted(order);

        Map<String, Object> p = written("OrderSubmitted");
        assertThat(p.get("buyerName")).isEqualTo("Jan Rolnik");
        assertThat(p.get("commissionNet")).isNotNull();
        @SuppressWarnings("unchecked")
        Map<String, Object> l = ((List<Map<String, Object>>) p.get("lines")).getFirst();
        assertThat(l.get("productId")).isNull();
        assertThat(l.get("sku")).isNull();
        assertThat(l.get("unitCostEstimateNet")).isNull();
    }

    @Test
    void submittedPrefersTheLegalName() {
        order.setBuyerLegalName("Rolnik Sp. z o.o.");
        line("offer-1", "mp-1", "590", new BigDecimal("6.00"));
        messages.orderSubmitted(order);
        Map<String, Object> p = written("OrderSubmitted");
        assertThat(p.get("buyerName")).isEqualTo("Rolnik Sp. z o.o.");
        @SuppressWarnings("unchecked")
        Map<String, Object> l = ((List<Map<String, Object>>) p.get("lines")).getFirst();
        assertThat(l.get("sku")).isEqualTo("590");
        assertThat(l.get("unitCostEstimateNet")).isNotNull();
    }

    @Test
    @DisplayName("OrderSubmitted with no legal name at all uses the buyer name")
    void submittedWithoutLegalName() {
        messages.orderSubmitted(order);
        assertThat(written("OrderSubmitted").get("buyerName")).isEqualTo("Jan Rolnik");
    }

    @Test
    @DisplayName("OrderCompleted without delivery facts: onTime/inFull default true, lead time to completion")
    void completedWithoutDeliveryFacts() {
        order.setCompletedAt(order.getPlacedAt().plus(Duration.ofHours(30)));
        messages.orderCompleted(order);
        Map<String, Object> p = written("OrderCompleted");
        assertThat(p.get("onTime")).isEqualTo(true);
        assertThat(p.get("inFull")).isEqualTo(true);
        assertThat(p.get("leadTimeHours")).isEqualTo(30.0);
    }

    @Test
    void completedWithDeliveryFacts() {
        order.setDeliveredAt(order.getPlacedAt().plus(Duration.ofHours(12)));
        order.setCompletedAt(order.getPlacedAt().plus(Duration.ofHours(90)));
        order.setOnTime(false);
        order.setInFull(false);
        messages.orderCompleted(order);
        Map<String, Object> p = written("OrderCompleted");
        assertThat(p.get("onTime")).isEqualTo(false);
        assertThat(p.get("inFull")).isEqualTo(false);
        assertThat(p.get("leadTimeHours")).isEqualTo(12.0);
    }

    @Test
    @DisplayName("ReserveStock: no geo → dropOff null, blank preferredAllocation → empty list")
    void reserveStockWithoutGeoOrPreference() {
        order.setLocationLat(52.0);
        order.setPreferredAllocation(" ");
        messages.reserveStock(order);
        Map<String, Object> p = written("ReserveStock");
        assertThat(p.get("dropOff")).isNull();
        assertThat(p.get("preferredAllocation")).isEqualTo(List.of());
    }

    @Test
    @DisplayName("ReserveStock: geo and the sourcing choice (note 39) are passed on")
    void reserveStockWithGeoAndPreference() {
        order.setLocationLat(52.0);
        order.setLocationLon(21.0);
        order.setPreferredAllocation("[{\"warehouseId\":\"wh-1\",\"offerId\":\"offer-1\",\"qty\":4}]");
        messages.reserveStock(order);
        Map<String, Object> p = written("ReserveStock");
        assertThat(p.get("dropOff")).isEqualTo(Map.of("lat", 52.0, "lon", 21.0));
        assertThat(p.get("preferredAllocation"))
                .isEqualTo(List.of(Map.of("warehouseId", "wh-1", "offerId", "offer-1", "qty", 4)));
    }

    @Test
    void reserveStockWithoutLatitude() {
        order.setLocationLon(21.0);
        messages.reserveStock(order);
        assertThat(written("ReserveStock").get("dropOff")).isNull();
    }

    @Test
    @DisplayName("IssueCreditNote with and without a dispute")
    void creditNote() {
        messages.issueCreditNote(order, new BigDecimal("50.00"), "ORDER_CANCELLED", null);
        Map<String, Object> p = written("IssueCreditNote");
        assertThat(p.get("disputeId")).isNull();
        assertThat(p.get("disputeNumber")).isNull();

        OrderEn other = order;
        DisputeEn d = new DisputeEn();
        d.setId(UUID.randomUUID());
        d.setNumber("SPR/1");
        messages.issueCreditNote(other, null, "DISPUTE", d);
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox, org.mockito.Mockito.times(2)).write(any(), any(), any(), eq("IssueCreditNote"), anyInt(), any(),
                payload.capture());
        @SuppressWarnings("unchecked")
        Map<String, Object> second = (Map<String, Object>) payload.getAllValues().get(1);
        assertThat(second.get("disputeNumber")).isEqualTo("SPR/1");
        assertThat(second.get("amountGross")).isNull();
    }

    @Test
    @DisplayName("CreateShipments: allocation without an order line keeps the offer; address skips blanks")
    void createShipmentsWithUnknownLine() {
        line("offer-1", "mp-1", " ", null);
        OrderAllocationEn known = new OrderAllocationEn();
        known.setWarehouseId("wh-1");
        known.setOfferId("offer-1");
        known.setQuantity(new BigDecimal("2.000"));
        order.addAllocation(known);
        OrderAllocationEn orphan = new OrderAllocationEn();
        orphan.setWarehouseId("wh-1");
        orphan.setOfferId("offer-x");
        orphan.setQuantity(new BigDecimal("1"));
        order.addAllocation(orphan);
        order.setLocationAddress(" ");
        order.setLocationCity("Płock");

        messages.createShipments(order);

        Map<String, Object> p = written("CreateShipments");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> pickups = (List<Map<String, Object>>) p.get("pickups");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> lines = (List<Map<String, Object>>) pickups.getFirst().get("lines");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).containsEntry("productId", "mp-1").containsEntry("qty", "2")
                .containsEntry("sku", null);
        assertThat(lines.get(1)).containsEntry("offerId", "offer-x").containsEntry("productId", null)
                .containsEntry("name", null);
        @SuppressWarnings("unchecked")
        Map<String, Object> dropOff = (Map<String, Object>) p.get("dropOff");
        assertThat(dropOff.get("address")).isEqualTo("Płock");
    }

    @Test
    void createShipmentsJoinsAddressAndCity() {
        order.setLocationAddress("ul. Polna 1");
        order.setLocationCity(null);
        messages.createShipments(order);
        @SuppressWarnings("unchecked")
        Map<String, Object> dropOff = (Map<String, Object>) written("CreateShipments").get("dropOff");
        assertThat(dropOff.get("address")).isEqualTo("ul. Polna 1");
    }
}
