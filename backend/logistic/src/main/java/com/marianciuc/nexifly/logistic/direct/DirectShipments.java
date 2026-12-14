package com.marianciuc.nexifly.logistic.direct;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.domain.DirectDeliveryEvents;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.load.LoadCalculator;
import com.marianciuc.nexifly.logistic.load.LoadResult;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.routing.Gazetteer;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.shipment.LoadProfiles;
import com.marianciuc.nexifly.logistic.shipment.ShipmentService;
import com.marianciuc.nexifly.logistic.tariff.SoloCostEstimator;
import com.marianciuc.nexifly.logistic.trip.TripEditing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Own-fleet delivery of direct sales (WS-6 §5.11). Lives in its own slice, reached from the inventory listener through
 * {@link DirectDeliveryEvents}, so that no new edge enters the frozen messaging/shipment/... package cycles.
 */
@Service
public class DirectShipments implements DirectDeliveryEvents {

    private static final Logger log = LoggerFactory.getLogger(DirectShipments.class);

    private final ShipmentRepository shipments;
    private final HandlingUnitRepository units;
    private final PickupPointRepository pickupPoints;
    private final VehicleTypeRepository vehicleTypes;
    private final DepotRepository depots;
    private final LoadCalculator loadCalculator;
    private final LoadProfiles loadProfiles;
    private final SoloCostEstimator soloCost;
    private final Gazetteer gazetteer;
    private final ShipmentService shipmentService;
    private final LogisticsEventPublisher events;
    private final TripEditing tripEditing;
    private final LogisticEntitlements entitlements;
    private final LogisticsProperties props;
    private final Json json;
    private final Clock clock;

    public DirectShipments(ShipmentRepository shipments, HandlingUnitRepository units, PickupPointRepository pickupPoints,
                           VehicleTypeRepository vehicleTypes, DepotRepository depots, LoadCalculator loadCalculator,
                           LoadProfiles loadProfiles, SoloCostEstimator soloCost, Gazetteer gazetteer,
                           ShipmentService shipmentService, LogisticsEventPublisher events, TripEditing tripEditing,
                           LogisticEntitlements entitlements, LogisticsProperties props, Json json, Clock clock) {
        this.shipments = shipments;
        this.units = units;
        this.pickupPoints = pickupPoints;
        this.vehicleTypes = vehicleTypes;
        this.depots = depots;
        this.loadCalculator = loadCalculator;
        this.loadProfiles = loadProfiles;
        this.soloCost = soloCost;
        this.gazetteer = gazetteer;
        this.shipmentService = shipmentService;
        this.events = events;
        this.tripEditing = tripEditing;
        this.entitlements = entitlements;
        this.props = props;
        this.json = json;
        this.clock = clock;
    }

    /**
     * {@code DirectDeliveryRequested} (WS-6 §5.11): a partner's own delivery of a direct sale becomes a shipment of
     * kind DIRECT in the partner's pool, AWAITING_READINESS until {@code DirectDeliveryReady}. Carrier = seller =
     * {@code companyId}; the buyer is unknown on the platform. A second event for the same sales order returns the
     * existing shipment, except a CANCELLED one, which is re-opened (the seller switched the mode back). Empty when
     * the company has no TRANSPORT module (dropped with a warning). A missing pickup point throws, so the listener's
     * normal error path retries the event once the warehouse projection arrives.
     */
    @Override
    @Transactional
    public Optional<ShipmentEn> createDirect(JsonNode p) {
        UUID salesOrderId = uuid(p, "salesOrderId");
        UUID companyId = uuid(p, "companyId");
        if (salesOrderId == null || companyId == null) {
            throw LogisticsErrors.unprocessable("COMMAND_INVALID", "DirectDeliveryRequested without salesOrderId/companyId");
        }
        if (!entitlements.transportEnabled(companyId)) {
            log.warn("DirectDeliveryRequested for {} dropped: company {} has no TRANSPORT module", salesOrderId, companyId);
            return Optional.empty();
        }
        Optional<ShipmentEn> existing = shipments.findBySalesOrderId(salesOrderId);
        if (existing.isPresent() && existing.get().getStatus() != ShipmentStatus.CANCELLED) {
            return existing;
        }
        UUID warehouseId = uuid(p, "warehouseId");
        PickupPointEn pickup = warehouseId == null ? null : pickupPoints.findById(warehouseId)
                .filter(pp -> companyId.equals(pp.getOwnerCompanyId())).orElse(null);
        if (pickup == null) {
            throw LogisticsErrors.notFound("Pickup point");
        }
        Instant now = clock.instant();
        LocalDate today = TimeSupport.today(clock);
        LocalDate date = parseDate(text(p, "date"), today);
        LocalTime from = parseTime(text(p, "windowFrom"), LocalTime.of(8, 0));
        LocalTime to = parseTime(text(p, "windowTo"), LocalTime.of(16, 0));
        String street = Optional.ofNullable(text(p, "street")).orElse("").trim();
        String postal = Optional.ofNullable(text(p, "postalCode")).orElse("").trim();
        String city = Optional.ofNullable(text(p, "city")).orElse("").trim();
        String address = street + ((postal + " " + city).isBlank() ? "" : ", " + (postal + " " + city).trim());
        GeoPoint drop = p.path("lat").isNumber() && p.path("lng").isNumber()
                ? new GeoPoint(p.path("lat").asDouble(), p.path("lng").asDouble())
                : gazetteer.geocode(address).orElse(Gazetteer.POLAND_CENTRE);
        List<Map<String, Object>> lines = new ArrayList<>();
        for (JsonNode l : p.path("lines")) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("productId", text(l, "productId"));
            line.put("qty", l.path("quantity").asDouble(0));
            lines.add(line);
        }
        LoadResult load = loadCalculator.calculate(loadProfiles.lines(json.tree(json.write(lines))));
        GeoPoint pickupGeo = new GeoPoint(pickup.getLat(), pickup.getLng());
        ShipmentEn s = existing.orElseGet(() -> {
            ShipmentEn n = new ShipmentEn();
            n.setId(UUID.randomUUID());
            n.setNumber(shipmentService.nextNumber(CarrierScope.ofCarrier(companyId, props), today));
            n.setCreatedAt(now);
            return n;
        });
        if (existing.isPresent()) {
            units.deleteAll(units.findByShipmentIdOrderBySeq(s.getId()));
            units.flush();
            s.setTripId(null);
            s.setPlanningRunId(null);
            s.setPickupEta(null);
            s.setDeliveryEta(null);
            s.setAttempts(0);
            s.setCarryOver(0);
            s.setRisk(Enums.Risk.LOW);
            s.setRiskCause(null);
        }
        s.setKind(ShipmentKind.DIRECT);
        s.setSalesOrderId(salesOrderId);
        s.setSalesOrderNumber(text(p, "number"));
        s.setSellerCompanyId(companyId);
        s.setBuyerCompanyId(null);
        s.setCarrierCompanyId(companyId);
        s.setWarehouseId(warehouseId);
        s.setSenderName(pickup.getCompanyName() == null ? "Magazyn" : pickup.getCompanyName());
        s.setPickupAddress(pickup.getAddress() == null ? "" : pickup.getAddress());
        s.setPickupLat(pickupGeo.lat());
        s.setPickupLng(pickupGeo.lng());
        String receiver = text(p, "receiverName");
        s.setReceiverName(receiver == null || receiver.isBlank() ? "Odbiorca" : receiver);
        s.setDropoffAddress(address);
        s.setDropoffCity(city);
        s.setDropoffLat(drop.lat());
        s.setDropoffLng(drop.lng());
        s.setWindowFrom(TimeSupport.at(date, from));
        s.setWindowTo(TimeSupport.at(date, to));
        s.setPoolDate(date);
        s.setLines(json.write(lines));
        shipmentService.applyLoad(s, load);
        try {
            s.setSoloCost(soloCost.estimate(load, load.units().size(), pickupGeo, drop,
                    vehicleTypes.findAllByOrderBySortOrder(), depots.findByCarrierCompanyIdOrderByCode(companyId)).cost());
        } catch (RuntimeException e) {
            log.warn("No solo cost for {}: {}", s.getNumber(), e.getMessage());
        }
        s.setStatus(ShipmentStatus.AWAITING_READINESS);
        s.setUpdatedAt(now);
        shipments.saveAndFlush(s);
        shipmentService.saveUnits(s, load);
        return Optional.of(s);
    }

    /**
     * {@code DirectDeliveryReady}: AWAITING_READINESS → READY_FOR_PLANNING; later states are a no-op. Without a
     * shipment it throws (the listener's retry path: Ready may overtake the projection), unless the company has no
     * TRANSPORT module, in which case the matching Requested was dropped and so is this.
     */
    @Override
    @Transactional
    public Optional<ShipmentEn> markDirectReady(UUID salesOrderId, UUID companyId) {
        Optional<ShipmentEn> found = shipments.findBySalesOrderId(salesOrderId);
        if (found.isEmpty()) {
            if (companyId != null && !entitlements.transportEnabled(companyId)) {
                log.warn("DirectDeliveryReady for {} dropped: company {} has no TRANSPORT module", salesOrderId, companyId);
                return Optional.empty();
            }
            throw LogisticsErrors.notFound("Direct shipment");
        }
        ShipmentEn s = found.get();
        if (s.getStatus() == ShipmentStatus.AWAITING_READINESS) {
            shipmentService.markReady(s);
            shipments.save(s);
        }
        return found;
    }

    /** {@code DirectDeliveryCancelled}: same path as {@code CancelShipments}; PICKED_UP and later are ignored. */
    @Override
    @Transactional
    public void cancelDirect(UUID salesOrderId, String reason) {
        Optional<ShipmentEn> found = shipments.findBySalesOrderId(salesOrderId);
        if (found.isEmpty()) {
            log.info("DirectDeliveryCancelled for {} ignored: no shipment", salesOrderId);
            return;
        }
        ShipmentEn s = found.get();
        ShipmentStatus previous = s.getStatus();
        if (!ShipmentEn.canTransition(previous, ShipmentStatus.CANCELLED)) {
            log.info("DirectDeliveryCancelled ignored for {} in {}", s.getNumber(), previous);
            return;
        }
        UUID tripId = s.getTripId();
        if (tripId != null) {
            tripEditing.detachShipment(tripId, s.getId());
        }
        s.setTripId(null);
        s.transitionTo(ShipmentStatus.CANCELLED, clock.instant());
        shipments.save(s);
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("previousStatus", previous.name());
        extra.put("removedFromTripId", tripId);
        extra.put("reason", reason);
        events.shipmentEvent("ShipmentCancelled", s, extra);
    }

    /** {@code ShipmentUnplanned} for inventory: the trip of the DIRECT shipment was cancelled, it waits in the pool. */
    @Override
    public void returnedToPool(ShipmentEn s, UUID removedFromTripId) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("previousStatus", ShipmentStatus.PLANNED.name());
        extra.put("removedFromTripId", removedFromTripId);
        extra.put("reason", "TRIP_CANCELLED");
        events.shipmentEvent("ShipmentUnplanned", s, extra);
    }

    private static LocalDate parseDate(String v, LocalDate fallback) {
        try {
            return v == null || v.isBlank() ? fallback : LocalDate.parse(v);
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static LocalTime parseTime(String v, LocalTime fallback) {
        try {
            return v == null || v.isBlank() ? fallback : LocalTime.parse(v);
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static UUID uuid(JsonNode node, String field) {
        String v = text(node, field);
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(v);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asString();
    }
}
