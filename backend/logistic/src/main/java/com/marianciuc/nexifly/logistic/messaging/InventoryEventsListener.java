package com.marianciuc.nexifly.logistic.messaging;

import java.time.Clock;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.logistic.domain.DirectDeliveryEvents;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.ProductLoadProfileEn;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ProductLoadProfileRepository;
import com.marianciuc.nexifly.logistic.shipment.ShipmentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Projections from {@code inventory-events} (vault 10 §6): {@code WarehouseUpserted} → pickup points,
 * {@code ProductLogisticsProfileChanged} → packaging profiles; warehouse readiness ({@code ShipmentReady} /
 * {@code OrderReadyForPickup}, emitted by the fulfilment "ready" action) → shipments READY_FOR_PLANNING.
 */
@Component
public class InventoryEventsListener {

    private static final Logger log = LoggerFactory.getLogger(InventoryEventsListener.class);

    private final IdempotentConsumer idempotent;
    private final PickupPointRepository pickupPoints;
    private final ProductLoadProfileRepository profiles;
    private final ShipmentService shipments;
    private final Json json;
    private final Clock clock;
    private DirectDeliveryEvents direct;

    public InventoryEventsListener(IdempotentConsumer idempotent, PickupPointRepository pickupPoints,
                                   ProductLoadProfileRepository profiles, ShipmentService shipments, Json json,
                                   Clock clock) {
        this.idempotent = idempotent;
        this.pickupPoints = pickupPoints;
        this.profiles = profiles;
        this.shipments = shipments;
        this.json = json;
        this.clock = clock;
    }

    /** Setter-injected: the constructor signature is fixed by the frozen architecture store and its tests. */
    @Autowired
    void setDirect(DirectDeliveryEvents direct) {
        this.direct = direct;
    }

    @KafkaListener(topics = "inventory-events", groupId = LogisticsCommandsListener.GROUP)
    public void onMessage(String message) {
        JsonNode envelope = json.tree(message);
        String eventType = envelope.path("eventType").asString("");
        String eventId = envelope.path("eventId").asString("");
        if (eventId.isBlank()) {
            return;
        }
        JsonNode p = envelope.path("payload");
        idempotent.runOnce(UUID.fromString(eventId), LogisticsCommandsListener.GROUP, () -> handle(eventType, p));
    }

    void handle(String eventType, JsonNode p) {
        switch (eventType) {
            case "WarehouseUpserted" -> warehouse(p);
            case "ProductLogisticsProfileChanged" -> profile(p);
            case "ShipmentReady", "OrderReadyForPickup", "FulfillmentReady", "FulfilmentReady" -> {
                String orderId = p.path("orderId").asString("");
                if (!orderId.isBlank()) {
                    String wh = p.path("warehouseId").asString("");
                    List<ShipmentService.ReadyUnit> ready = new java.util.ArrayList<>();
                    for (JsonNode u : p.path("units")) {
                        String sscc = u.path("sscc").asString("");
                        if (!sscc.isBlank()) {
                            ready.add(new ShipmentService.ReadyUnit(sscc, u.path("type").asString(""),
                                    u.path("weightKg").asDouble(0)));
                        }
                    }
                    shipments.markOrderReady(UUID.fromString(orderId), wh.isBlank() ? null : UUID.fromString(wh), ready);
                }
            }
            case "DirectDeliveryRequested" -> direct.createDirect(p);
            case "DirectDeliveryReady" -> {
                UUID salesOrderId = uuidOrNull(p.path("salesOrderId").asString(""));
                if (salesOrderId != null) {
                    direct.markDirectReady(salesOrderId, uuidOrNull(p.path("companyId").asString("")));
                }
            }
            case "DirectDeliveryCancelled" -> {
                UUID salesOrderId = uuidOrNull(p.path("salesOrderId").asString(""));
                if (salesOrderId != null) {
                    direct.cancelDirect(salesOrderId, p.path("reason").asString("ORDER_CANCELLED"));
                }
            }
            default -> log.trace("Ignoring inventory event {}", eventType);
        }
    }

    private static UUID uuidOrNull(String v) {
        return v.isBlank() ? null : UUID.fromString(v);
    }

    private void warehouse(JsonNode p) {
        UUID id = UUID.fromString(p.path("warehouseId").asString());
        PickupPointEn pp = pickupPoints.findById(id).orElseGet(() -> {
            PickupPointEn n = new PickupPointEn();
            n.setWarehouseId(id);
            return n;
        });
        pp.setOwnerCompanyId(UUID.fromString(p.path("ownerCompanyId").asString()));
        pp.setCode(p.path("code").asString(pp.getCode() == null ? "WH" : pp.getCode()));
        pp.setCompanyName(p.path("companyName").asString(p.path("name").asString(
                pp.getCompanyName() == null ? "Magazyn" : pp.getCompanyName())));
        pp.setAddress(p.path("address").asString(""));
        pp.setLat(p.path("lat").asDouble());
        pp.setLng(p.path("lon").asDouble(p.path("lng").asDouble()));
        pp.setServiceTimeMin(p.path("serviceTimeMin").asInt(15));
        pp.setDockCount(Math.max(1, p.path("dockCount").asInt(2)));
        pp.setAutoReady(p.path("autoReady").asBoolean(pp.isAutoReady()));
        JsonNode window = p.path("pickupWindows").path(0);
        if (window.has("from") && window.has("to")) {
            pp.setWindowFrom(LocalTime.parse(window.path("from").asString()));
            pp.setWindowTo(LocalTime.parse(window.path("to").asString()));
        }
        pp.setUpdatedAt(clock.instant());
        pickupPoints.save(pp);
    }

    private void profile(JsonNode p) {
        UUID productId = UUID.fromString(p.path("productId").asString());
        ProductLoadProfileEn profile = profiles.findById(productId).orElseGet(() -> {
            ProductLoadProfileEn n = new ProductLoadProfileEn();
            n.setProductId(productId);
            return n;
        });
        String seller = p.path("sellerCompanyId").asString("");
        profile.setSellerCompanyId(seller.isBlank() ? null : UUID.fromString(seller));
        profile.setPackaging(json.write(p.path("packaging")));
        profile.setUpdatedAt(clock.instant());
        profiles.save(profile);
    }
}
