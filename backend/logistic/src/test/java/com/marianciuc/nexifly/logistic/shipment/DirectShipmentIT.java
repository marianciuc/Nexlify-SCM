package com.marianciuc.nexifly.logistic.shipment;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.it.LogisticIntegrationTestBase;
import com.marianciuc.nexifly.logistic.messaging.InventoryEventsListener;
import com.marianciuc.nexifly.logistic.planning.PlanningRunService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** WS-6 §5.11: own-fleet delivery events of direct sales become DIRECT shipments of the partner pool. */
@Import(DirectShipmentIT.ClockConfig.class)
class DirectShipmentIT extends LogisticIntegrationTestBase {

    static final Instant TUESDAY_10_00_WARSAW = Instant.parse("2026-12-08T09:00:00Z");
    static final LocalDate DELIVERY = LocalDate.of(2026, 12, 10);

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(TUESDAY_10_00_WARSAW);
        }
    }

    @Autowired
    InventoryEventsListener inventory;
    @Autowired
    ShipmentRepository shipments;
    @Autowired
    TripStopRepository stops;
    @Autowired
    LogisticEntitlements entitlements;
    @Autowired
    PlanningRunService planning;
    @Autowired
    Json json;

    /** A seller with TRANSPORT and a Kraków warehouse (pickup point projection). */
    record Seller(UUID company, UUID warehouse) {
    }

    Seller seller(boolean transport) {
        UUID company = UUID.randomUUID();
        UUID warehouse = UUID.randomUUID();
        if (transport) {
            tx.executeWithoutResult(st -> {
                entitlements.lockForCompany(company);
                jdbc.update("UPDATE company_entitlements SET modules = 'TRANSPORT' WHERE company_id = ?", company);
            });
        }
        jdbc.update("""
                INSERT INTO pickup_points (warehouse_id, owner_company_id, code, company_name, address, lat, lng)
                VALUES (?, ?, 'KRK1', 'Mega-Trade', 'ul. Półłanki 18, 30-740 Kraków', 50.0275, 20.0167)""",
                warehouse, company);
        return new Seller(company, warehouse);
    }

    String envelope(UUID eventId, String type, UUID aggregate, UUID tenant, Map<String, Object> payload) {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("eventId", eventId.toString());
        env.put("eventType", type);
        env.put("eventVersion", 1);
        env.put("occurredAt", "2026-12-08T09:00:00Z");
        env.put("producer", "inventory-service");
        env.put("aggregateType", "SalesOrder");
        env.put("aggregateId", aggregate.toString());
        env.put("tenantId", tenant.toString());
        env.put("payload", payload);
        return json.write(env);
    }

    Map<String, Object> requested(Seller s, UUID salesOrder, String number, String receiver) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("salesOrderId", salesOrder.toString());
        p.put("number", number);
        p.put("companyId", s.company().toString());
        p.put("warehouseId", s.warehouse().toString());
        p.put("receiverName", receiver);
        p.put("street", "ul. Długa 5");
        p.put("postalCode", "31-147");
        p.put("city", "Kraków");
        p.put("lat", 50.0647);
        p.put("lng", 19.945);
        p.put("date", DELIVERY.toString());
        p.put("windowFrom", "09:00");
        p.put("windowTo", "13:30");
        p.put("note", "brama od podwórza");
        p.put("lines", List.of(Map.of("productId", UUID.randomUUID().toString(), "quantity", 12)));
        return p;
    }

    void send(Seller s, UUID salesOrder, String type, Map<String, Object> payload) {
        inventory.onMessage(envelope(UUID.randomUUID(), type, salesOrder, s.company(), payload));
    }

    void request(Seller s, UUID salesOrder, String number) {
        send(s, salesOrder, "DirectDeliveryRequested", requested(s, salesOrder, number, "Hurtownia Bałtyk"));
    }

    void ready(Seller s, UUID salesOrder, String number) {
        send(s, salesOrder, "DirectDeliveryReady", Map.of("salesOrderId", salesOrder.toString(), "number", number,
                "companyId", s.company().toString(), "warehouseId", s.warehouse().toString()));
    }

    void cancel(Seller s, UUID salesOrder, String number, String reason) {
        send(s, salesOrder, "DirectDeliveryCancelled", Map.of("salesOrderId", salesOrder.toString(), "number", number,
                "companyId", s.company().toString(), "reason", reason));
    }

    ShipmentEn shipment(UUID salesOrder) {
        return shipments.findBySalesOrderId(salesOrder).orElseThrow();
    }

    CarrierScope partner(Seller s) {
        return new CarrierScope(s.company(), CarrierKind.PARTNER, null, null);
    }

    @Test
    @DisplayName("requestedCreatesDirectShipmentInPartnerPool")
    void requestedCreatesDirectShipmentInPartnerPool() {
        Seller s = seller(true);
        UUID so = UUID.randomUUID();
        request(s, so, "ZS/2026/12/0042");
        ready(s, so, "ZS/2026/12/0042");

        ShipmentEn sh = shipment(so);
        assertThat(sh.getKind()).isEqualTo(ShipmentKind.DIRECT);
        assertThat(sh.getCarrierCompanyId()).isEqualTo(s.company());
        assertThat(sh.getSellerCompanyId()).isEqualTo(s.company());
        assertThat(sh.getBuyerCompanyId()).isNull();
        assertThat(sh.getOrderId()).isNull();
        assertThat(sh.getSalesOrderNumber()).isEqualTo("ZS/2026/12/0042");
        assertThat(sh.getNumber()).isEqualTo("DW/2026/12/0001");
        assertThat(sh.getPoolDate()).isEqualTo(DELIVERY);
        assertThat(sh.getPickupAddress()).isEqualTo("ul. Półłanki 18, 30-740 Kraków");
        assertThat(sh.getPickupLat()).isEqualTo(50.0275);
        assertThat(sh.getSenderName()).isEqualTo("Mega-Trade");
        assertThat(sh.getReceiverName()).isEqualTo("Hurtownia Bałtyk");
        assertThat(sh.getDropoffAddress()).isEqualTo("ul. Długa 5, 31-147 Kraków");
        assertThat(sh.getDropoffCity()).isEqualTo("Kraków");
        assertThat(sh.getDropoffLat()).isEqualTo(50.0647);
        assertThat(sh.getWindowFrom()).isEqualTo(Instant.parse("2026-12-10T08:00:00Z"));
        assertThat(sh.getWindowTo()).isEqualTo(Instant.parse("2026-12-10T12:30:00Z"));
        assertThat(sh.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
        assertThat(json.tree(sh.getLines()).path(0).path("qty").asDouble()).isEqualTo(12.0);

        var pool = planning.pool(partner(s), DELIVERY);
        assertThat(pool).extracting("number").containsExactly("DW/2026/12/0001");
        assertThat(pool.get(0).orderNumber()).isEqualTo("ZS/2026/12/0042");
    }

    @Test
    @DisplayName("replayCreatesNoSecondShipment")
    void replayCreatesNoSecondShipment() {
        Seller s = seller(true);
        UUID so = UUID.randomUUID();
        UUID sameEvent = UUID.randomUUID();
        String message = envelope(sameEvent, "DirectDeliveryRequested", so, s.company(), requested(s, so, "ZS/1", "A"));
        inventory.onMessage(message);
        inventory.onMessage(message);
        inventory.onMessage(envelope(UUID.randomUUID(), "DirectDeliveryRequested", so, s.company(),
                requested(s, so, "ZS/1", "Changed")));

        assertThat(shipments.findAll().stream().filter(x -> so.equals(x.getSalesOrderId()))).hasSize(1);
        assertThat(shipment(so).getReceiverName()).as("existing shipment returned unchanged").isEqualTo("A");
    }

    @Test
    @DisplayName("rerequestAfterCancelReopensShipment")
    void rerequestAfterCancelReopensShipment() {
        Seller s = seller(true);
        UUID so = UUID.randomUUID();
        request(s, so, "ZS/2");
        String number = shipment(so).getNumber();
        UUID id = shipment(so).getId();
        ready(s, so, "ZS/2");
        cancel(s, so, "ZS/2", "MODE_CHANGED");
        assertThat(shipment(so).getStatus()).isEqualTo(ShipmentStatus.CANCELLED);

        Map<String, Object> again = requested(s, so, "ZS/2", "Nowy odbiorca");
        again.put("street", "ul. Nowa 1");
        again.put("date", DELIVERY.plusDays(1).toString());
        again.put("windowFrom", "10:00");
        again.put("windowTo", "12:00");
        again.put("lines", List.of(Map.of("productId", UUID.randomUUID().toString(), "quantity", 30)));
        send(s, so, "DirectDeliveryRequested", again);

        assertThat(shipments.findAll().stream().filter(x -> so.equals(x.getSalesOrderId()))).hasSize(1);
        ShipmentEn sh = shipment(so);
        assertThat(sh.getId()).isEqualTo(id);
        assertThat(sh.getNumber()).isEqualTo(number);
        assertThat(sh.getStatus()).isEqualTo(ShipmentStatus.AWAITING_READINESS);
        assertThat(sh.getReceiverName()).isEqualTo("Nowy odbiorca");
        assertThat(sh.getDropoffAddress()).startsWith("ul. Nowa 1");
        assertThat(sh.getPoolDate()).isEqualTo(DELIVERY.plusDays(1));
        assertThat(sh.getWindowFrom()).isEqualTo(Instant.parse("2026-12-11T09:00:00Z"));
        assertThat(json.tree(sh.getLines()).path(0).path("qty").asDouble()).isEqualTo(30.0);
        assertThat(sh.getTripId()).isNull();

        ready(s, so, "ZS/2");
        assertThat(shipment(so).getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
    }

    @Test
    @DisplayName("readyMovesToPlanning")
    void readyMovesToPlanning() {
        Seller s = seller(true);
        UUID so = UUID.randomUUID();
        request(s, so, "ZS/3");
        assertThat(shipment(so).getStatus()).isEqualTo(ShipmentStatus.AWAITING_READINESS);
        assertThat(planning.pool(partner(s), DELIVERY)).isEmpty();
        ready(s, so, "ZS/3");
        assertThat(shipment(so).getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);

        ShipmentEn sh = shipment(so);
        sh.setStatus(ShipmentStatus.PLANNED);
        shipments.save(sh);
        ready(s, so, "ZS/3");
        assertThat(shipment(so).getStatus()).as("later states: no-op").isEqualTo(ShipmentStatus.PLANNED);
    }

    @Test
    @DisplayName("readyBeforeShipmentExistsFailsForRetry")
    void readyBeforeShipmentExistsFailsForRetry() {
        Seller s = seller(true);
        UUID so = UUID.randomUUID();
        assertThatThrownBy(() -> ready(s, so, "ZS/4")).isNotNull();
        request(s, so, "ZS/4");
        ready(s, so, "ZS/4");
        assertThat(shipment(so).getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
    }

    @Test
    @DisplayName("missingPickupPointFailsForRetry")
    void missingPickupPointFailsForRetry() {
        Seller s = seller(true);
        UUID so = UUID.randomUUID();
        Map<String, Object> p = requested(s, so, "ZS/5", "A");
        p.put("warehouseId", UUID.randomUUID().toString());
        assertThatThrownBy(() -> send(s, so, "DirectDeliveryRequested", p)).isNotNull();
        assertThat(shipments.findBySalesOrderId(so)).isEmpty();
    }

    @Test
    @DisplayName("cancelBeforePlanningRemovesFromPool")
    void cancelBeforePlanningRemovesFromPool() {
        Seller s = seller(true);
        UUID so = UUID.randomUUID();
        request(s, so, "ZS/6");
        ready(s, so, "ZS/6");
        assertThat(planning.pool(partner(s), DELIVERY)).hasSize(1);
        cancel(s, so, "ZS/6", "ORDER_CANCELLED");
        assertThat(planning.pool(partner(s), DELIVERY)).isEmpty();
        assertThat(shipment(so).getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
        cancel(s, so, "ZS/6", "ORDER_CANCELLED");
        assertThat(outbox(shipment(so).getId(), "ShipmentCancelled")).hasSize(1);
    }

    @Test
    @DisplayName("cancelOnPlannedTripRemovesStop")
    void cancelOnPlannedTripRemovesStop() {
        Seller s = seller(true);
        UUID so = UUID.randomUUID();
        request(s, so, "ZS/7");
        ready(s, so, "ZS/7");
        UUID tripId = UUID.randomUUID();
        UUID stopId = UUID.randomUUID();
        String tag = suffix();
        ShipmentEn sh = shipment(so);
        tx.executeWithoutResult(st -> {
            TripEn t = new TripEn();
            t.setId(tripId);
            t.setNumber("TW-" + tag);
            t.setCarrierCompanyId(s.company());
            t.setTripDate(DELIVERY);
            t.setStatus(TripStatus.DRAFT);
            t.setPlate("KR " + tag);
            t.setVehicleTypeCode("TRUCK_12T");
            t.setVehicleDescription("TRUCK 12 t");
            t.setDepotCode("KRK");
            jdbc.update("INSERT INTO trips (id, number, carrier_company_id, trip_date, status, plate, vehicle_type_code,"
                    + " vehicle_description, depot_code) VALUES (?,?,?,?,?,?,?,?,?)", t.getId(), t.getNumber(),
                    s.company(), DELIVERY, "DRAFT", t.getPlate(), "TRUCK_12T", "TRUCK 12 t", "KRK");
            TripStopEn stop = new TripStopEn();
            stop.setId(stopId);
            stop.setTripId(tripId);
            stop.setSeq(1);
            stop.setKind(StopKind.DELIVERY);
            stop.setCompany("Hurtownia Bałtyk");
            stop.setPlace("Kraków");
            stop.setWindowFrom("09:00");
            stop.setWindowTo("13:30");
            stop.setEta("10:00");
            stop.setShipmentIds(json.write(List.of(sh.getId().toString())));
            stops.save(stop);
            ShipmentEn x = shipments.findById(sh.getId()).orElseThrow();
            x.setStatus(ShipmentStatus.PLANNED);
            x.setTripId(tripId);
            shipments.save(x);
        });

        cancel(s, so, "ZS/7", "MODE_CHANGED");

        ShipmentEn after = shipment(so);
        assertThat(after.getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
        assertThat(after.getTripId()).isNull();
        assertThat(stops.findByTripIdOrderBySeq(tripId)).isEmpty();
        JsonNode event = json.tree((String) outbox(after.getId(), "ShipmentCancelled").get(0).get("payload")).path("payload");
        assertThat(event.path("previousStatus").asString()).isEqualTo("PLANNED");
        assertThat(event.path("reason").asString()).isEqualTo("MODE_CHANGED");
        assertThat(event.path("removedFromTripId").asString()).isEqualTo(tripId.toString());
    }

    @Test
    @DisplayName("cancelAfterPickupIgnored")
    void cancelAfterPickupIgnored() {
        Seller s = seller(true);
        UUID so = UUID.randomUUID();
        request(s, so, "ZS/8");
        ready(s, so, "ZS/8");
        ShipmentEn sh = shipment(so);
        sh.setStatus(ShipmentStatus.PICKED_UP);
        shipments.save(sh);
        cancel(s, so, "ZS/8", "ORDER_CANCELLED");
        assertThat(shipment(so).getStatus()).isEqualTo(ShipmentStatus.PICKED_UP);
        assertThat(outbox(sh.getId(), "ShipmentCancelled")).isEmpty();
    }

    @Test
    @DisplayName("directEventsOfCompanyWithoutModuleDropped")
    void directEventsOfCompanyWithoutModuleDropped() {
        Seller s = seller(false);
        UUID so = UUID.randomUUID();
        request(s, so, "ZS/9");
        ready(s, so, "ZS/9");
        cancel(s, so, "ZS/9", "ORDER_CANCELLED");
        assertThat(shipments.findBySalesOrderId(so)).isEmpty();
    }

    @Test
    @DisplayName("statusEventsCarryDirectKindAndSalesOrder")
    void statusEventsCarryDirectKindAndSalesOrder() {
        Seller s = seller(true);
        UUID so = UUID.randomUUID();
        request(s, so, "ZS/10");
        cancel(s, so, "ZS/10", "ORDER_CANCELLED");
        ShipmentEn sh = shipment(so);
        Map<String, Object> row = outbox(sh.getId(), "ShipmentCancelled").get(0);
        JsonNode p = json.tree((String) row.get("payload")).path("payload");
        assertThat(p.path("kind").asString()).isEqualTo("DIRECT");
        assertThat(p.path("salesOrderId").asString()).isEqualTo(so.toString());
        assertThat(p.path("salesOrderNumber").asString()).isEqualTo("ZS/10");
        assertThat(p.path("carrierCompanyId").asString()).isEqualTo(s.company().toString());
        assertThat(p.path("shipmentNumber").asString()).isEqualTo(sh.getNumber());
        assertThat(row.get("tenant_id").toString()).isEqualTo(s.company().toString());
    }

    @Test
    @DisplayName("platformPoolNeverShowsDirect")
    void platformPoolNeverShowsDirect() {
        Seller s = seller(true);
        UUID so = UUID.randomUUID();
        request(s, so, "ZS/11");
        ready(s, so, "ZS/11");
        CarrierScope platform = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);
        assertThat(planning.pool(platform, DELIVERY)).extracting("number").doesNotContain(shipment(so).getNumber());
        assertThat(planning.pool(partner(s), DELIVERY)).hasSize(1);
    }
}
