package com.marianciuc.nexifly.logistic.shipment;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.CarrierNumbers;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.common.NumberSequences;
import com.marianciuc.nexifly.logistic.common.Sscc;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DeliveryQuoteEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DeliveryMode;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
import com.marianciuc.nexifly.logistic.domain.HandlingUnitEn;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.repo.DeliveryQuoteRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.load.HuSpec;
import com.marianciuc.nexifly.logistic.load.LoadCalculator;
import com.marianciuc.nexifly.logistic.load.LoadResult;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.routing.Gazetteer;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.tariff.SoloCostEstimator;
import com.marianciuc.nexifly.logistic.trip.TripEditing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Shipments are created only by the saga command {@code CreateShipments} (WP-12): one shipment per pickup warehouse,
 * idempotent by {@code orderId + warehouseId}; handling units from {@link LoadCalculator}; C_solo stored for the
 * allocation. {@code CancelShipments} removes not yet picked-up shipments (picked-up ones keep going, vault 10 §3).
 */
@Service
public class ShipmentService {

    private static final Logger log = LoggerFactory.getLogger(ShipmentService.class);

    private final ShipmentRepository shipments;
    private final HandlingUnitRepository units;
    private final PickupPointRepository pickupPoints;
    private final VehicleTypeRepository vehicleTypes;
    private final DepotRepository depots;
    private final LoadCalculator loadCalculator;
    private final LoadProfiles loadProfiles;
    private final SoloCostEstimator soloCost;
    private final Gazetteer gazetteer;
    private final NumberSequences sequences;
    private final LogisticsEventPublisher events;
    private final TripEditing tripEditing;
    private final LogisticsProperties props;
    private final Json json;
    private final Clock clock;
    private DeliveryQuoteRepository quotes;
    private com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements entitlements;

    public ShipmentService(ShipmentRepository shipments, HandlingUnitRepository units,
                           PickupPointRepository pickupPoints, VehicleTypeRepository vehicleTypes,
                           DepotRepository depots, LoadCalculator loadCalculator, LoadProfiles loadProfiles,
                           SoloCostEstimator soloCost, Gazetteer gazetteer, NumberSequences sequences,
                           LogisticsEventPublisher events, TripEditing tripEditing, LogisticsProperties props,
                           Json json, Clock clock) {
        this.shipments = shipments;
        this.units = units;
        this.pickupPoints = pickupPoints;
        this.vehicleTypes = vehicleTypes;
        this.depots = depots;
        this.loadCalculator = loadCalculator;
        this.loadProfiles = loadProfiles;
        this.soloCost = soloCost;
        this.gazetteer = gazetteer;
        this.sequences = sequences;
        this.events = events;
        this.tripEditing = tripEditing;
        this.props = props;
        this.json = json;
        this.clock = clock;
    }

    /** Setter-injected: the constructor signature is recorded in the T-ARCH-01 freeze store (WS-6 §5.12). */
    @Autowired
    void setQuotes(DeliveryQuoteRepository quotes) {
        this.quotes = quotes;
    }

    @Autowired
    void setEntitlements(com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements entitlements) {
        this.entitlements = entitlements;
    }

    /** {@code CreateShipments} (docs/contracts/events/logistics-commands.md). Replies {@code ShipmentsCreated}. */
    @Transactional
    public List<ShipmentEn> createShipments(JsonNode p) {
        UUID orderId = uuid(p, "orderId");
        if (orderId == null) {
            throw LogisticsErrors.unprocessable("COMMAND_INVALID", "CreateShipments without orderId");
        }
        Instant now = clock.instant();
        JsonNode dropOff = p.path("dropOff");
        String address = dropOff.path("address").asString("");
        GeoPoint dropPoint = point(dropOff, address);
        Instant windowFrom = instant(p.path("window").path("from"), now.plusSeconds(86_400));
        Instant windowTo = instant(p.path("window").path("to"), windowFrom.plusSeconds(4 * 3600));
        LocalDate today = TimeSupport.today(clock);
        LocalDate deliveryDate = windowFrom.atZone(TimeSupport.ZONE).toLocalDate();
        LocalDate poolDate = deliveryDate.isBefore(today) ? today : deliveryDate;
        String receiver = firstText(p, "buyerName", "receiverName");
        if (receiver == null) {
            receiver = firstText(dropOff, "name", "companyName");
        }
        String city = Gazetteer.cityOf(address).orElse("");
        if (receiver == null) {
            receiver = city.isBlank() ? "Odbiorca " + text(p, "orderNumber") : "Odbiorca · " + city;
        }
        BigDecimal deliveryPrice = decimal(p.path("deliveryPriceNet").path("amount"));
        JsonNode pickups = p.path("pickups");
        int pickupCount = Math.max(1, pickups.size());

        UUID quoteId = uuid(p, "quoteId");
        UUID sellerCompanyId = uuid(p, "sellerCompanyId");
        UUID carrierId = carrierOf(quoteId, sellerCompanyId, text(p, "deliveryMode"), orderId);
        CarrierScope carrier = CarrierScope.ofCarrier(carrierId, props);

        List<ShipmentEn> result = new ArrayList<>();
        for (JsonNode pickup : pickups) {
            UUID warehouseId = uuid(pickup, "warehouseId");
            Optional<ShipmentEn> existing = shipments.findByOrderIdAndWarehouseId(orderId, warehouseId);
            if (existing.isPresent()) {
                result.add(existing.get());
                continue;
            }
            Optional<PickupPointEn> point = warehouseId == null ? Optional.empty() : pickupPoints.findById(warehouseId);
            ShipmentEn s = new ShipmentEn();
            s.setId(UUID.randomUUID());
            s.setNumber(nextNumber(carrier, today));
            s.setKind(ShipmentKind.ORDER);
            s.setOrderId(orderId);
            s.setOrderNumber(text(p, "orderNumber"));
            s.setSellerCompanyId(sellerCompanyId);
            s.setBuyerCompanyId(uuid(p, "buyerCompanyId"));
            s.setCarrierCompanyId(carrierId);
            s.setWarehouseId(warehouseId);
            String sender = firstText(p, "sellerName", "senderName");
            s.setSenderName(point.map(PickupPointEn::getCompanyName).orElse(sender != null ? sender : "Magazyn sprzedawcy"));
            s.setPickupAddress(point.map(PickupPointEn::getAddress).orElse(""));
            GeoPoint pickupGeo = point.map(pp -> new GeoPoint(pp.getLat(), pp.getLng()))
                    .orElseGet(() -> sellerFallback(s.getSellerCompanyId()));
            s.setPickupLat(pickupGeo.lat());
            s.setPickupLng(pickupGeo.lng());
            s.setReceiverName(receiver);
            s.setDropoffLocationId(uuid(dropOff, "locationId"));
            s.setDropoffAddress(address);
            s.setDropoffCity(city);
            s.setDropoffLat(dropPoint.lat());
            s.setDropoffLng(dropPoint.lng());
            s.setWindowFrom(windowFrom);
            s.setWindowTo(windowTo);
            s.setPoolDate(poolDate);
            s.setLines(json.write(pickup.path("lines")));
            s.setQuoteId(quoteId);
            if (deliveryPrice != null) {
                s.setDeliveryPriceNet(deliveryPrice.divide(BigDecimal.valueOf(pickupCount), 2, java.math.RoundingMode.HALF_UP));
            }
            LoadResult load = loadCalculator.calculate(loadProfiles.lines(pickup.path("lines")));
            applyLoad(s, load);
            try {
                s.setSoloCost(soloCost.estimate(load, load.units().size(), pickupGeo, dropPoint,
                        vehicleTypes.findAllByOrderBySortOrder(),
                        depots.findByCarrierCompanyIdOrderByCode(carrierId)).cost());
            } catch (RuntimeException e) {
                log.warn("No solo cost for {}: {}", s.getNumber(), e.getMessage());
            }
            boolean autoReady = props.shipments().autoReady() || point.map(PickupPointEn::isAutoReady).orElse(false);
            s.setStatus(autoReady ? ShipmentStatus.READY_FOR_PLANNING : ShipmentStatus.AWAITING_READINESS);
            s.setCreatedAt(now);
            s.setUpdatedAt(now);
            shipments.save(s);
            saveUnits(s, load);
            result.add(s);
        }
        publishCreated(orderId, text(p, "orderNumber"), result);
        return result;
    }

    /**
     * The carrier is the one of the quote row (WS-6 §5.12); no quote, an unknown one or one without a carrier keeps the
     * order on the platform fleet. The quote wins over the command's {@code deliveryMode}; a mismatch is logged.
     */
    private UUID carrierOf(UUID quoteId, UUID sellerCompanyId, String commandMode, UUID orderId) {
        UUID platform = props.platformCarrierId();
        DeliveryQuoteEn quote = quoteId == null || quotes == null ? null : quotes.findById(quoteId).orElse(null);
        UUID carrier = platform;
        if (quote != null && quote.getDeliveryMode() == DeliveryMode.SELLER && quote.getCarrierCompanyId() != null) {
            if (sellerCompanyId != null && sellerCompanyId.equals(quote.getCarrierCompanyId())) {
                if (entitlements == null || entitlements.transportEnabled(sellerCompanyId)) {
                    carrier = quote.getCarrierCompanyId();
                } else {
                    log.warn("Quote {} of order {} names seller {} but its TRANSPORT module is off; platform fleet used",
                            quoteId, orderId, sellerCompanyId);
                }
            } else {
                log.warn("Quote {} of order {} names carrier {} that is not the seller {}; platform fleet used", quoteId,
                        orderId, quote.getCarrierCompanyId(), sellerCompanyId);
            }
        }
        DeliveryMode mode = platform.equals(carrier) ? DeliveryMode.PLATFORM : DeliveryMode.SELLER;
        if (commandMode != null && !commandMode.isBlank() && !mode.name().equalsIgnoreCase(commandMode)) {
            log.warn("CreateShipments of order {} says deliveryMode {}, quote {} says {}; the quote wins", orderId,
                    commandMode, quoteId, mode);
        }
        return carrier;
    }

    private void publishCreated(UUID orderId, String orderNumber, List<ShipmentEn> created) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (ShipmentEn s : created) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("shipmentId", s.getId());
            item.put("shipmentNumber", s.getNumber());
            item.put("warehouseId", s.getWarehouseId());
            item.put("status", s.getStatus().name());
            item.put("load", Map.of("weightKg", s.getWeightKg(), "volumeM3", s.getVolumeM3(),
                    "palletPlaces", s.getFloorUnits() / 10.0, "ldm", s.getLdm()));
            list.add(item);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", orderId);
        payload.put("orderNumber", orderNumber);
        if (!created.isEmpty()) {
            payload.put("buyerCompanyId", created.get(0).getBuyerCompanyId());
            payload.put("sellerCompanyId", created.get(0).getSellerCompanyId());
        }
        payload.put("shipments", list);
        if (!created.isEmpty() && created.get(0).getCarrierCompanyId() != null) {
            payload.put("carrierCompanyId", created.get(0).getCarrierCompanyId());
        }
        events.publish("ShipmentsCreated", "Order", orderId, payload);
    }

    public void applyLoad(ShipmentEn s, LoadResult load) {
        s.setWeightKg(load.weightKg());
        s.setVolumeM3(load.volumeM3());
        s.setFloorUnits(load.floorUnits());
        s.setLdm(load.ldm());
        s.setHuCount(load.units().size());
        s.setMaxHuLengthMm(load.maxHuLengthMm());
        s.setMaxHuHeightMm(load.maxHuHeightMm());
    }

    public void saveUnits(ShipmentEn s, LoadResult load) {
        int seq = 1;
        for (HuSpec spec : load.units()) {
            HandlingUnitEn hu = new HandlingUnitEn();
            hu.setId(UUID.randomUUID());
            hu.setShipmentId(s.getId());
            hu.setSeq(seq++);
            hu.setSscc(Sscc.of(sequences.nextGlobal("sscc", 1000)));
            hu.setKind(spec.kind());
            hu.setLengthMm(spec.lengthMm());
            hu.setWidthMm(spec.widthMm());
            hu.setHeightMm(spec.heightMm());
            hu.setWeightKg(spec.weightKg());
            hu.setStackable(spec.stackable());
            units.save(hu);
        }
    }

    /** {@code CancelShipments}: replies {@code ShipmentCancelled} per removed shipment; PICKED_UP is ignored. */
    @Transactional
    public void cancelShipments(UUID orderId, String reason) {
        Instant now = clock.instant();
        for (ShipmentEn s : shipments.findByOrderIdOrderByCreatedAt(orderId)) {
            ShipmentStatus previous = s.getStatus();
            if (!ShipmentEn.canTransition(previous, ShipmentStatus.CANCELLED)) {
                log.info("CancelShipments ignored for {} in {} (physical fact wins, vault 10 §3)", s.getNumber(), previous);
                continue;
            }
            UUID tripId = s.getTripId();
            if (tripId != null) {
                tripEditing.detachShipment(tripId, s.getId());
            }
            s.setTripId(null);
            s.transitionTo(ShipmentStatus.CANCELLED, now);
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("previousStatus", previous.name());
            extra.put("removedFromTripId", tripId);
            extra.put("reason", reason);
            events.shipmentEvent("ShipmentCancelled", s, extra);
        }
    }

    /** Warehouse readiness (vault 10 §4.1): AWAITING_READINESS → READY_FOR_PLANNING. Idempotent. */
    @Transactional
    public ShipmentEn markReady(ShipmentEn s) {
        if (s.getStatus() == ShipmentStatus.AWAITING_READINESS) {
            s.transitionTo(ShipmentStatus.READY_FOR_PLANNING, clock.instant());
            LocalDate today = TimeSupport.today(clock);
            if (s.getPoolDate().isBefore(today)) {
                s.setPoolDate(today);
            }
        }
        return s;
    }

    @Transactional
    public List<ShipmentEn> markOrderReady(UUID orderId, UUID warehouseId) {
        return markOrderReady(orderId, warehouseId, List.of());
    }

    /** Handling unit packed by the seller's warehouse (inventory {@code ShipmentReady.units[]}). */
    public record ReadyUnit(String sscc, String type, double weightKg) {
    }

    /**
     * {@code ShipmentReady}: READY_FOR_PLANNING, and the warehouse's packed units become the shipment's handling
     * units. Inventory prints the SSCC labels at packing, so the dock/driver scans must validate against those codes
     * (inventory is the source of HU identity; logistic keeps the planned dimensions).
     */
    @Transactional
    public List<ShipmentEn> markOrderReady(UUID orderId, UUID warehouseId, List<ReadyUnit> ready) {
        List<ShipmentEn> list = shipments.findByOrderIdOrderByCreatedAt(orderId).stream()
                .filter(s -> warehouseId == null || warehouseId.equals(s.getWarehouseId()))
                .toList();
        list.forEach(this::markReady);
        if (list.size() == 1 && ready != null && !ready.isEmpty()) {
            adoptUnits(list.get(0), ready);
        }
        return list;
    }

    private void adoptUnits(ShipmentEn s, List<ReadyUnit> ready) {
        List<HandlingUnitEn> planned = units.findByShipmentIdOrderBySeq(s.getId());
        if (planned.stream().anyMatch(HandlingUnitEn::isLocked)) {
            return;
        }
        HandlingUnitEn template = planned.isEmpty() ? null : planned.get(0);
        units.deleteAll(planned);
        units.flush();
        int seq = 1;
        double total = 0;
        for (ReadyUnit r : ready) {
            String sscc = Sscc.normalize(r.sscc());
            if (units.findBySscc(sscc).isPresent()) {
                continue;
            }
            HandlingUnitEn hu = new HandlingUnitEn();
            hu.setId(UUID.randomUUID());
            hu.setShipmentId(s.getId());
            hu.setSeq(seq++);
            hu.setSscc(sscc);
            hu.setKind("BOX".equalsIgnoreCase(r.type()) ? HuKind.PARCELS : HuKind.EUR);
            hu.setLengthMm(template == null ? 1200 : template.getLengthMm());
            hu.setWidthMm(template == null ? 800 : template.getWidthMm());
            hu.setHeightMm(template == null ? 1200 : template.getHeightMm());
            hu.setWeightKg(r.weightKg() > 0 ? r.weightKg() : template == null ? 0 : template.getWeightKg());
            hu.setStackable(template != null && template.isStackable());
            units.save(hu);
            total += hu.getWeightKg();
        }
        s.setHuCount(seq - 1);
        if (total > 0) {
            s.setWeightKg(total);
        }
    }

    public String nextNumber(CarrierScope scope, LocalDate date) {
        String prefix = String.format("%s/%d/%02d", CarrierNumbers.shipmentPrefix(scope), date.getYear(), date.getMonthValue());
        long serial = sequences.next(scope, prefix, scope.isPlatform() ? 100 : 0);
        return prefix + "/" + String.format("%04d", serial);
    }

    private GeoPoint sellerFallback(UUID sellerCompanyId) {
        if (sellerCompanyId != null) {
            List<PickupPointEn> own = pickupPoints.findByOwnerCompanyIdOrderByCode(sellerCompanyId);
            if (!own.isEmpty()) {
                return new GeoPoint(own.get(0).getLat(), own.get(0).getLng());
            }
        }
        return Gazetteer.POLAND_CENTRE;
    }

    private GeoPoint point(JsonNode node, String address) {
        JsonNode lat = node.get("lat");
        JsonNode lon = node.has("lon") ? node.get("lon") : node.get("lng");
        if (lat != null && lon != null && lat.isNumber() && lon.isNumber()) {
            return new GeoPoint(lat.asDouble(), lon.asDouble());
        }
        return gazetteer.geocode(address).orElse(Gazetteer.POLAND_CENTRE);
    }

    static UUID uuid(JsonNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull() || v.asString().isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(v.asString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asString();
    }

    static String firstText(JsonNode node, String... fields) {
        for (String f : fields) {
            String v = text(node, f);
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    static Instant instant(JsonNode node, Instant fallback) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return fallback;
        }
        try {
            return java.time.OffsetDateTime.parse(node.asString()).toInstant();
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    static BigDecimal decimal(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        try {
            return new BigDecimal(node.asString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
