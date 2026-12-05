package com.marianciuc.nexifly.logistic.it;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.HandlingUnitEn;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ProductLoadProfileRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.messaging.InventoryEventsListener;
import com.marianciuc.nexifly.logistic.messaging.LogisticsCommandsListener;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Saga participant on PostgreSQL: {@code logistics-commands} and {@code inventory-events} through the idempotent
 * consumer, replies in {@code outbox_events} in the same transaction (vault 06 §4–§7, vault 10 §3/§4.1).
 */
@Tag("integration")
class SagaMessagingIntegrationTest extends LogisticIntegrationTestBase {

    @Autowired
    LogisticsCommandsListener commands;
    @Autowired
    InventoryEventsListener inventory;
    @Autowired
    ShipmentRepository shipments;
    @Autowired
    HandlingUnitRepository units;
    @Autowired
    PickupPointRepository pickupPoints;
    @Autowired
    ProductLoadProfileRepository profiles;
    @Autowired
    DepotRepository depots;
    @Autowired
    Json json;

    final UUID seller = UUID.randomUUID();
    final UUID buyer = UUID.randomUUID();
    final UUID warehouse = UUID.randomUUID();
    final UUID orderId = UUID.randomUUID();

    @BeforeEach
    void depot() {
        if (depots.findByCarrierCompanyIdAndCode(CARRIER, "SZZ").isEmpty()) {
            DepotEn d = new DepotEn();
            d.setId(UUID.randomUUID());
            d.setCarrierCompanyId(CARRIER);
            d.setCode("SZZ");
            d.setName("SZZ · Szczecin");
            d.setAddress("ul. Portowa 1, 70-001 Szczecin");
            d.setLat(53.43);
            d.setLng(14.55);
            depots.save(d);
        }
    }

    String envelope(UUID eventId, String type, Object payload) {
        return json.write(Map.of("eventId", eventId.toString(), "eventType", type, "eventVersion", 1,
                "producer", "it", "payload", payload));
    }

    void warehouseUpserted() {
        inventory.onMessage(envelope(UUID.randomUUID(), "WarehouseUpserted", Map.of("warehouseId", warehouse.toString(),
                "ownerCompanyId", seller.toString(), "code", "SZZ-" + suffix().substring(0, 3), "name", "Agro-Pol Szczecin",
                "address", "ul. Gdańska 14, 70-660 Szczecin", "lat", 53.43, "lon", 14.55, "dockCount", 3,
                "pickupWindows", List.of(Map.of("from", "08:00", "to", "15:00")))));
    }

    Map<String, Object> createShipments() {
        return Map.of("orderId", orderId.toString(), "orderNumber", "ZAM/IT/" + suffix(),
                "sellerCompanyId", seller.toString(), "buyerCompanyId", buyer.toString(), "buyerName", "Hurtownia Bałtyk",
                "dropOff", Map.of("address", "ul. Marynarki Polskiej 55, 80-557 Gdańsk"),
                "window", Map.of("from", "2027-03-02T08:00:00+01:00", "to", "2027-03-02T12:00:00+01:00"),
                "deliveryPriceNet", Map.of("amount", "320.00", "currency", "PLN"),
                "pickups", List.of(Map.of("warehouseId", warehouse.toString(),
                        "lines", List.of(Map.of("offerId", "o-1", "qty", 60)))));
    }

    @Test
    void createShipmentsIsExactlyOnceAndRepliesThroughTheOutbox() {
        warehouseUpserted();
        PickupPointEn pp = pickupPoints.findById(warehouse).orElseThrow();
        assertThat(pp.getCompanyName()).isEqualTo("Agro-Pol Szczecin");
        assertThat(pp.getDockCount()).isEqualTo(3);

        UUID eventId = UUID.randomUUID();
        String message = envelope(eventId, "CreateShipments", createShipments());
        commands.onMessage(message);
        commands.onMessage(message);

        List<ShipmentEn> created = shipments.findByOrderIdOrderByCreatedAt(orderId);
        assertThat(created).hasSize(1);
        ShipmentEn s = created.getFirst();
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.AWAITING_READINESS);
        assertThat(s.getSenderName()).isEqualTo("Agro-Pol Szczecin");
        assertThat(s.getDropoffCity()).isEqualTo("Gdańsk");
        assertThat(s.getDeliveryPriceNet()).isEqualByComparingTo("320.00");
        assertThat(s.getSoloCost()).as("C_solo from the SZZ depot over the fallback matrix").isPositive();
        assertThat(s.getNumber()).startsWith("DST/");
        List<HandlingUnitEn> hu = units.findByShipmentIdOrderBySeq(s.getId());
        assertThat(hu).hasSize(s.getHuCount()).isNotEmpty();
        assertThat(hu).allSatisfy(u -> assertThat(u.getSscc()).hasSize(20));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE event_id = ? AND consumer = 'logistic'",
                Long.class, eventId)).isEqualTo(1L);

        List<Map<String, Object>> replies = outbox(orderId, "ShipmentsCreated");
        assertThat(replies).as("redelivery is a no-op").hasSize(1);
        assertThat(replies.getFirst()).containsEntry("aggregate_type", "Order")
                .containsEntry("topic", "logistics-events").containsEntry("message_key", orderId.toString())
                .containsEntry("tenant_id", CARRIER);
        JsonNode envelope = json.tree((String) replies.getFirst().get("payload"));
        assertThat(envelope.path("eventType").asString()).isEqualTo("ShipmentsCreated");
        assertThat(envelope.path("payload").path("shipments").path(0).path("shipmentId").asString())
                .isEqualTo(s.getId().toString());

        commands.onMessage(envelope(UUID.randomUUID(), "CreateShipments", createShipments()));
        assertThat(shipments.findByOrderIdOrderByCreatedAt(orderId)).as("idempotent by order + warehouse").hasSize(1);
        assertThat(outbox(orderId, "ShipmentsCreated")).hasSize(2);
    }

    @Test
    void warehouseReadinessAdoptsThePackedUnitsAndCancelRemovesTheShipment() {
        warehouseUpserted();
        commands.onMessage(envelope(UUID.randomUUID(), "CreateShipments", createShipments()));
        ShipmentEn s = shipments.findByOrderIdOrderByCreatedAt(orderId).getFirst();
        String sscc = "3590" + String.format("%014d", Math.abs(UUID.randomUUID().getMostSignificantBits() % 100_000_000_000_000L));

        inventory.onMessage(envelope(UUID.randomUUID(), "ShipmentReady", Map.of("orderId", orderId.toString(),
                "warehouseId", warehouse.toString(), "units", List.of(Map.of("sscc", "00" + sscc, "type", "PALLET",
                        "weightKg", 412.5)))));

        ShipmentEn ready = shipments.findById(s.getId()).orElseThrow();
        assertThat(ready.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
        assertThat(ready.getHuCount()).isEqualTo(1);
        assertThat(ready.getWeightKg()).isEqualTo(412.5);
        assertThat(units.findByShipmentIdOrderBySeq(s.getId())).extracting(HandlingUnitEn::getSscc).containsExactly(sscc);

        commands.onMessage(envelope(UUID.randomUUID(), "CancelShipments", Map.of("orderId", orderId.toString(),
                "reason", "BUYER_CANCELLED")));

        assertThat(shipments.findById(s.getId()).orElseThrow().getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
        List<Map<String, Object>> cancelled = outbox(orderId, "ShipmentCancelled");
        assertThat(cancelled).hasSize(1);
        JsonNode payload = json.tree((String) cancelled.getFirst().get("payload")).path("payload");
        assertThat(payload.path("previousStatus").asString()).isEqualTo("READY_FOR_PLANNING");
        assertThat(payload.path("reason").asString()).isEqualTo("BUYER_CANCELLED");
        assertThat(payload.path("shipmentNumber").asString()).isEqualTo(s.getNumber());
        assertThat(outboxTypes(orderId)).containsExactly("ShipmentsCreated", "ShipmentCancelled");
    }

    @Test
    void productProfileIsProjected() {
        UUID product = UUID.randomUUID();
        inventory.onMessage(envelope(UUID.randomUUID(), "ProductLogisticsProfileChanged", Map.of(
                "productId", product.toString(), "sellerCompanyId", seller.toString(),
                "packaging", List.of(Map.of("level", "UNIT", "unitsPerLevel", 1, "lengthMm", 300, "widthMm", 200,
                        "heightMm", 100, "grossWeightKg", 2.5, "stackable", true)))));

        assertThat(profiles.findById(product)).hasValueSatisfying(p -> {
            assertThat(p.getSellerCompanyId()).isEqualTo(seller);
            assertThat(json.tree(p.getPackaging()).path(0).path("level").asString()).isEqualTo("UNIT");
        });
    }
}
