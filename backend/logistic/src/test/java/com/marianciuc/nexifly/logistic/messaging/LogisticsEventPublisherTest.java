package com.marianciuc.nexifly.logistic.messaging;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.money.Money;
import com.marianciuc.nexifly.logistic.config.LogisticsConfig;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** {@code logistics-events} envelope: aggregate per order (ordering), tenant = carrier, common shipment fields. */
class LogisticsEventPublisherTest {

    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-0000000000c1");

    final OutboxWriter outbox = mock(OutboxWriter.class);
    final LogisticsEventPublisher publisher = new LogisticsEventPublisher(outbox,
            new LogisticsProperties(CARRIER, null, null, null, null, null));

    static ShipmentEn shipment(ShipmentKind kind, UUID orderId) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber("DST/2026/11/0001");
        s.setKind(kind);
        s.setOrderId(orderId);
        s.setOrderNumber(orderId == null ? null : "ZAM-1");
        s.setWarehouseId(UUID.randomUUID());
        s.setBuyerCompanyId(UUID.randomUUID());
        s.setSellerCompanyId(UUID.randomUUID());
        return s;
    }

    static final UUID PARTNER = UUID.fromString("00000000-0000-0000-0000-000000000030");

    @SuppressWarnings("unchecked")
    Map<String, Object> capturedFor(UUID tenant, String type, String aggregateType, UUID aggregateId) {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).write(eq(aggregateType), eq(aggregateId), eq(LogisticsConfig.EVENTS_TOPIC), eq(type), eq(1),
                eq(tenant), payload.capture());
        return (Map<String, Object>) payload.getValue();
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> captured(String type, String aggregateType, UUID aggregateId) {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).write(eq(aggregateType), eq(aggregateId), eq(LogisticsConfig.EVENTS_TOPIC), eq(type), eq(1),
                eq(CARRIER), payload.capture());
        return (Map<String, Object>) payload.getValue();
    }

    @Test
    void publishWritesTheOutboxRowUnderTheCarrierTenant() {
        UUID id = UUID.randomUUID();
        publisher.publish("TripCompleted", "Trip", id, Map.of("tripNumber", "TR-1"));
        assertThat(captured("TripCompleted", "Trip", id)).containsEntry("tripNumber", "TR-1");
    }

    @Test
    void orderShipmentEventIsKeyedByTheOrderAndCarriesTheCommonFields() {
        UUID orderId = UUID.randomUUID();
        ShipmentEn s = shipment(ShipmentKind.ORDER, orderId);

        publisher.shipmentEvent("ShipmentPickedUp", s, Map.of("tripNumber", "TR-7"));

        Map<String, Object> p = captured("ShipmentPickedUp", "Order", orderId);
        assertThat(p).containsEntry("orderId", orderId).containsEntry("orderNumber", "ZAM-1")
                .containsEntry("shipmentId", s.getId()).containsEntry("shipmentNumber", "DST/2026/11/0001")
                .containsEntry("kind", "ORDER").containsEntry("warehouseId", s.getWarehouseId())
                .containsEntry("buyerCompanyId", s.getBuyerCompanyId())
                .containsEntry("sellerCompanyId", s.getSellerCompanyId()).containsEntry("tripNumber", "TR-7")
                .doesNotContainKey("transferId");
    }

    @Test
    void transferAndOrderlessShipmentsAreKeyedByTheShipment() {
        ShipmentEn transfer = shipment(ShipmentKind.TRANSFER, UUID.randomUUID());
        publisher.shipmentEvent("DeliveryRiskChanged", transfer, Map.of());
        assertThat(captured("DeliveryRiskChanged", "Shipment", transfer.getId()))
                .containsEntry("kind", "TRANSFER").containsEntry("transferId", transfer.getId());

        ShipmentEn orphan = shipment(ShipmentKind.ORDER, null);
        publisher.shipmentEvent("ShipmentCancelled", orphan, Map.of());
        assertThat(captured("ShipmentCancelled", "Shipment", orphan.getId())).containsEntry("orderId", null);
    }

    @Test
    void moneyIsRoundedToGroszeAndNullSafe() {
        assertThat(LogisticsEventPublisher.money(null)).isNull();
        assertThat(LogisticsEventPublisher.money(new BigDecimal("12.345")))
                .isEqualTo(Money.of("12.35", Money.PLN));
    }

    @Test
    void runAggregateIdIsStableNameBasedUuid() {
        UUID expected = UUID.nameUUIDFromBytes("planning-run-42".getBytes(StandardCharsets.UTF_8));
        assertThat(LogisticsEventPublisher.runAggregateId(42)).isEqualTo(expected)
                .isEqualTo(LogisticsEventPublisher.runAggregateId(42))
                .isNotEqualTo(LogisticsEventPublisher.runAggregateId(43));
    }

    @Test
    void missingCarrierKeepsPlatformDefaultAndDoesNotThrow() {
        UUID id = UUID.randomUUID();
        publisher.publish("DockSlotChanged", "DockSlot", id, Map.of("slotId", "x"));
        assertThat(capturedFor(CARRIER, "DockSlotChanged", "DockSlot", id)).doesNotContainKey("carrierKind");
    }

    @Test
    void envelopeTenantIsShipmentCarrier() {
        UUID orderId = UUID.randomUUID();
        ShipmentEn s = shipment(ShipmentKind.ORDER, orderId);
        s.setCarrierCompanyId(PARTNER);

        publisher.shipmentEvent("ShipmentDelivered", s, Map.of());

        Map<String, Object> p = capturedFor(PARTNER, "ShipmentDelivered", "Order", orderId);
        assertThat(p).containsEntry("carrierCompanyId", PARTNER).containsEntry("carrierKind", "PARTNER")
                .containsEntry("kind", "ORDER").doesNotContainKey("salesOrderId");
    }

    @Test
    void platformShipmentKeepsPlatformTenant() {
        UUID orderId = UUID.randomUUID();
        ShipmentEn s = shipment(ShipmentKind.ORDER, orderId);
        s.setCarrierCompanyId(CARRIER);

        publisher.shipmentEvent("ShipmentPickedUp", s, Map.of());

        assertThat(capturedFor(CARRIER, "ShipmentPickedUp", "Order", orderId))
                .containsEntry("carrierCompanyId", CARRIER).containsEntry("carrierKind", "PLATFORM");
    }

    @Test
    void directShipmentCarriesSalesOrder() {
        ShipmentEn s = shipment(ShipmentKind.DIRECT, null);
        s.setCarrierCompanyId(PARTNER);
        UUID salesOrderId = UUID.randomUUID();
        s.setSalesOrderId(salesOrderId);
        s.setSalesOrderNumber("SO-9");

        publisher.shipmentEvent("ShipmentPlanned", s, Map.of());

        assertThat(capturedFor(PARTNER, "ShipmentPlanned", "Shipment", s.getId()))
                .containsEntry("kind", "DIRECT").containsEntry("salesOrderId", salesOrderId)
                .containsEntry("salesOrderNumber", "SO-9").containsEntry("carrierKind", "PARTNER");
    }

    @Test
    void runAndTripAndDocumentEventsCarryCarrier() {
        UUID run = UUID.randomUUID();
        UUID trip = UUID.randomUUID();
        UUID doc = UUID.randomUUID();
        publisher.publish("PlanningRunCompleted", "PlanningRun", run, Map.of("carrierCompanyId", PARTNER));
        publisher.publish("TripCompleted", "Trip", trip, Map.of("carrierCompanyId", CARRIER));
        publisher.publish("TransportDocumentIssued", "Trip", doc, Map.of("carrierCompanyId", PARTNER));

        assertThat(capturedFor(PARTNER, "PlanningRunCompleted", "PlanningRun", run))
                .containsEntry("carrierKind", "PARTNER");
        assertThat(capturedFor(CARRIER, "TripCompleted", "Trip", trip)).containsEntry("carrierKind", "PLATFORM");
        assertThat(capturedFor(PARTNER, "TransportDocumentIssued", "Trip", doc))
                .containsEntry("carrierCompanyId", PARTNER).containsEntry("carrierKind", "PARTNER");
    }
}
