package com.marianciuc.nexifly.logistic.messaging;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.ProductLoadProfileEn;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ProductLoadProfileRepository;
import com.marianciuc.nexifly.logistic.shipment.ShipmentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** {@code inventory-events} projections: pickup points, packaging profiles, warehouse readiness. */
class InventoryEventsListenerTest {

    static final Instant NOW = Instant.parse("2026-11-27T08:00:00Z");

    final Json json = new Json(JsonMapper.builder().build());
    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final PickupPointRepository pickupPoints = mock(PickupPointRepository.class);
    final ProductLoadProfileRepository profiles = mock(ProductLoadProfileRepository.class);
    final ShipmentService shipments = mock(ShipmentService.class);
    final InventoryEventsListener listener = new InventoryEventsListener(idempotent, pickupPoints, profiles, shipments,
            json, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void runsTheHandler() {
        when(idempotent.runOnce(any(), anyString(), any())).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(2)).run();
            return true;
        });
    }

    void send(String type, Object payload) {
        listener.onMessage(json.write(Map.of("eventId", UUID.randomUUID().toString(), "eventType", type,
                "payload", payload)));
    }

    PickupPointEn savedPoint() {
        ArgumentCaptor<PickupPointEn> captor = ArgumentCaptor.forClass(PickupPointEn.class);
        verify(pickupPoints).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void newWarehouseBecomesAPickupPoint() {
        UUID wh = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        when(pickupPoints.findById(wh)).thenReturn(Optional.empty());

        Map<String, Object> p = new java.util.LinkedHashMap<>(Map.of("warehouseId", wh.toString(),
                "ownerCompanyId", owner.toString(), "code", "SZZ-1", "name", "Agro-Pol Szczecin",
                "address", "ul. Gdańska 14, 70-660 Szczecin", "lat", 53.43, "lon", 14.55, "serviceTimeMin", 20,
                "dockCount", 0, "autoReady", true));
        p.put("pickupWindows", List.of(Map.of("from", "08:00", "to", "15:30")));
        send("WarehouseUpserted", p);

        verify(idempotent).runOnce(any(), eq("logistic"), any());
        PickupPointEn pp = savedPoint();
        assertThat(pp.getWarehouseId()).isEqualTo(wh);
        assertThat(pp.getOwnerCompanyId()).isEqualTo(owner);
        assertThat(pp.getCode()).isEqualTo("SZZ-1");
        assertThat(pp.getCompanyName()).isEqualTo("Agro-Pol Szczecin");
        assertThat(pp.getAddress()).isEqualTo("ul. Gdańska 14, 70-660 Szczecin");
        assertThat(pp.getLat()).isEqualTo(53.43);
        assertThat(pp.getLng()).isEqualTo(14.55);
        assertThat(pp.getServiceTimeMin()).isEqualTo(20);
        assertThat(pp.getDockCount()).as("at least one dock").isEqualTo(1);
        assertThat(pp.isAutoReady()).isTrue();
        assertThat(pp.getWindowFrom()).isEqualTo(LocalTime.of(8, 0));
        assertThat(pp.getWindowTo()).isEqualTo(LocalTime.of(15, 30));
        assertThat(pp.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void existingWarehouseKeepsItsValuesWhereTheEventIsSilent() {
        UUID wh = UUID.randomUUID();
        PickupPointEn existing = new PickupPointEn();
        existing.setWarehouseId(wh);
        existing.setCode("OLD");
        existing.setCompanyName("Stara nazwa");
        existing.setAutoReady(true);
        when(pickupPoints.findById(wh)).thenReturn(Optional.of(existing));

        send("WarehouseUpserted", Map.of("warehouseId", wh.toString(), "ownerCompanyId", UUID.randomUUID().toString(),
                "lat", 52.0, "lng", 21.0));

        PickupPointEn pp = savedPoint();
        assertThat(pp).isSameAs(existing);
        assertThat(pp.getCode()).isEqualTo("OLD");
        assertThat(pp.getCompanyName()).isEqualTo("Stara nazwa");
        assertThat(pp.getLng()).as("lng accepted when lon is absent").isEqualTo(21.0);
        assertThat(pp.getDockCount()).isEqualTo(2);
        assertThat(pp.getServiceTimeMin()).isEqualTo(15);
        assertThat(pp.isAutoReady()).isTrue();
        assertThat(pp.getWindowFrom()).isEqualTo(LocalTime.of(7, 0));
    }

    @Test
    void warehouseWithoutNameGetsDefaults() {
        UUID wh = UUID.randomUUID();
        when(pickupPoints.findById(wh)).thenReturn(Optional.empty());
        send("WarehouseUpserted", Map.of("warehouseId", wh.toString(), "ownerCompanyId", UUID.randomUUID().toString(),
                "pickupWindows", List.of(Map.of("from", "08:00"))));
        PickupPointEn pp = savedPoint();
        assertThat(pp.getCode()).isEqualTo("WH");
        assertThat(pp.getCompanyName()).isEqualTo("Magazyn");
        assertThat(pp.getAddress()).isEmpty();
        assertThat(pp.getWindowFrom()).as("incomplete window ignored").isEqualTo(LocalTime.of(7, 0));
    }

    @Test
    void productProfileIsProjectedWithItsPackaging() {
        UUID product = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        when(profiles.findById(product)).thenReturn(Optional.empty());

        send("ProductLogisticsProfileChanged", Map.of("productId", product.toString(), "sellerCompanyId",
                seller.toString(), "packaging", List.of(Map.of("level", "UNIT", "unitsPerLevel", 1))));

        ArgumentCaptor<ProductLoadProfileEn> captor = ArgumentCaptor.forClass(ProductLoadProfileEn.class);
        verify(profiles).save(captor.capture());
        ProductLoadProfileEn p = captor.getValue();
        assertThat(p.getProductId()).isEqualTo(product);
        assertThat(p.getSellerCompanyId()).isEqualTo(seller);
        assertThat(json.tree(p.getPackaging()).path(0).path("level").asString()).isEqualTo("UNIT");
        assertThat(p.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void productProfileWithoutSellerUpdatesTheExistingRow() {
        UUID product = UUID.randomUUID();
        ProductLoadProfileEn existing = new ProductLoadProfileEn();
        existing.setProductId(product);
        existing.setSellerCompanyId(UUID.randomUUID());
        when(profiles.findById(product)).thenReturn(Optional.of(existing));

        send("ProductLogisticsProfileChanged", Map.of("productId", product.toString(), "packaging", List.of()));

        verify(profiles).save(existing);
        assertThat(existing.getSellerCompanyId()).isNull();
        assertThat(existing.getPackaging()).isEqualTo("[]");
    }

    @Test
    void readinessMarksTheOrderReadyWithThePackedUnits() {
        UUID order = UUID.randomUUID();
        UUID wh = UUID.randomUUID();
        send("ShipmentReady", Map.of("orderId", order.toString(), "warehouseId", wh.toString(),
                "units", List.of(Map.of("sscc", "00359012340000000017", "type", "PALLET", "weightKg", 310.5),
                        Map.of("sscc", "", "type", "BOX"), Map.of("type", "BOX"))));

        verify(shipments).markOrderReady(order, wh,
                List.of(new ShipmentService.ReadyUnit("00359012340000000017", "PALLET", 310.5)));
    }

    @Test
    void readinessAliasesAndMissingWarehouse() {
        UUID order = UUID.randomUUID();
        for (String type : List.of("OrderReadyForPickup", "FulfillmentReady", "FulfilmentReady")) {
            send(type, Map.of("orderId", order.toString()));
        }
        verify(shipments, org.mockito.Mockito.times(3)).markOrderReady(order, null, List.of());
    }

    @Test
    void readinessWithoutOrderAndUnknownEventsAreIgnored() {
        send("ShipmentReady", Map.of("warehouseId", UUID.randomUUID().toString()));
        send("StockAdjusted", Map.of());
        verifyNoInteractions(shipments, pickupPoints, profiles);
    }

    @Test
    void messageWithoutEventIdIsDropped() {
        listener.onMessage(json.write(Map.of("eventType", "WarehouseUpserted", "payload", Map.of())));
        verify(idempotent, never()).runOnce(any(), anyString(), any());
    }

    @Test
    void stockAndProductEventsOfAnUnpublishedProductAreIgnored() {
        UUID product = UUID.randomUUID();
        UUID company = UUID.randomUUID();
        UUID warehouse = UUID.randomUUID();
        UUID doc = UUID.randomUUID();
        send("StockReceived", Map.of("warehouseId", warehouse, "productId", product, "offerId", product,
                "batchNumber", "B1", "qty", 12, "documentId", doc, "unitCostNet", "4.50"));
        send("StockConsumed", Map.of("reservationId", UUID.randomUUID(), "wzNumber", "WZ/1", "consumedAfterRelease", false,
                "movements", List.of(Map.of("offerId", product, "batchNumber", "B1", "qty", 2, "unitCostNet", "4.50")),
                "cogsNet", "9.00"));
        send("StockLevelLow", Map.of("productId", product, "offerId", product, "sku", "SKU-1", "warehouseId", warehouse,
                "available", 3, "reorderPoint", 5, "sellerCompanyId", company, "notify", List.of("WAREHOUSE")));
        send("CostAdjusted", Map.of("documentId", doc, "offerId", product, "batchNumber", "B1", "consumedQty", 2,
                "cogsAdjustmentNet", "0.20", "orderShares", List.of()));
        send("StockAdjusted", Map.of("documentId", doc, "type", "RW", "warehouseId", warehouse,
                "lines", List.of(Map.of("offerId", product, "qty", -1)), "valueNet", "4.50"));
        send("ProductUpserted", Map.of("productId", product, "companyId", company, "sku", "SKU-1", "name", "Klej",
                "baseUnit", "szt", "vatRate", "23", "status", "ACTIVE", "published", false));
        verifyNoInteractions(pickupPoints, profiles, shipments);
    }
}
