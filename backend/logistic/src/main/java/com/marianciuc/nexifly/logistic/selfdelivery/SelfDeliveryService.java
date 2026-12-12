package com.marianciuc.nexifly.logistic.selfdelivery;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.carrier.FleetAudit;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.domain.DeliveryQuoteEn;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DeliveryMode;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.VehicleStatus;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.SellerOffers;
import com.marianciuc.nexifly.logistic.domain.repo.DeliveryQuoteRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.commons.money.Money;
import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.routing.RoutingService;
import com.marianciuc.nexifly.logistic.selfdelivery.SelfDeliveryDtos.SelfDeliveryInput;
import com.marianciuc.nexifly.logistic.selfdelivery.SelfDeliveryDtos.SelfDeliveryView;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Dostawa własna" (WS-6 §5.12): the seller's settings and the offer a quote may make instead of the platform fleet.
 * Own slice: it needs routing, pickup points and the repositories, which the leaf slice {@code carrier} may not use.
 */
@Service
public class SelfDeliveryService implements SellerOffers {

    static final String NOT_READY = "SELF_DELIVERY_NOT_READY";
    private static final String AUDIT_ACTION = "SELF_DELIVERY_UPDATED";
    private static final String AUDIT_ENTITY = "SELF_DELIVERY";

    private final SelfDeliveryRepository settings;
    private final DepotRepository depots;
    private final VehicleRepository vehicles;
    private final DriverRepository drivers;
    private final PickupPointRepository pickupPoints;
    private final RoutingService routing;
    private final LogisticEntitlements entitlements;
    private final FleetAudit audit;
    private final DeliveryQuoteRepository quotes;
    private final Json json;
    private final Clock clock;

    public SelfDeliveryService(SelfDeliveryRepository settings, DepotRepository depots, VehicleRepository vehicles,
                               DriverRepository drivers, PickupPointRepository pickupPoints, RoutingService routing,
                               LogisticEntitlements entitlements, FleetAudit audit, DeliveryQuoteRepository quotes, Json json,
                               Clock clock) {
        this.settings = settings;
        this.depots = depots;
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.pickupPoints = pickupPoints;
        this.routing = routing;
        this.entitlements = entitlements;
        this.audit = audit;
        this.quotes = quotes;
        this.json = json;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------- settings

    @Transactional(readOnly = true)
    public SelfDeliveryView view(CarrierScope scope) {
        return settings.findById(scope.carrierId()).map(SelfDeliveryService::toView)
                .orElseGet(() -> toView(defaults(scope.carrierId())));
    }

    @Transactional
    public SelfDeliveryView update(CarrierScope scope, SelfDeliveryInput in) {
        SelfDeliverySettingsEn row = settings.findById(scope.carrierId()).orElseGet(() -> defaults(scope.carrierId()));
        if (in.version() != null && in.version() != versionOf(row)) {
            throw new ObjectOptimisticLockingFailureException(SelfDeliverySettingsEn.class, scope.carrierId());
        }
        Map<String, Object> before = fields(row);
        if (in.enabled() != null) {
            row.setEnabled(in.enabled());
        }
        if (in.depotCode() != null) {
            row.setDepotCode(in.depotCode().trim());
        }
        if (in.radiusKm() != null) {
            row.setRadiusKm(in.radiusKm());
        }
        if (in.basePriceNet() != null) {
            row.setBasePriceNet(new BigDecimal(in.basePriceNet()).setScale(2, RoundingMode.HALF_UP));
        }
        if (in.pricePerKmNet() != null) {
            row.setPricePerKmNet(new BigDecimal(in.pricePerKmNet()).setScale(2, RoundingMode.HALF_UP));
        }
        if (in.leadDays() != null) {
            row.setLeadDays(in.leadDays());
        }
        if (row.isEnabled()) {
            requireReady(scope, row.getDepotCode());
        }
        row.setUpdatedAt(clock.instant());
        row.setUpdatedBy(scope.actorEmail());
        SelfDeliverySettingsEn saved = settings.saveAndFlush(row);
        audit.recordChanges(scope, AUDIT_ACTION, AUDIT_ENTITY, scope.carrierId().toString(), "Dostawa własna", before,
                fields(saved));
        return toView(saved);
    }

    private void requireReady(CarrierScope scope, String depotCode) {
        List<String> missing = new ArrayList<>();
        if (depotCode.isBlank() || depots.findByCarrierCompanyIdAndCode(scope.carrierId(), depotCode).isEmpty()) {
            missing.add("DEPOT");
        }
        if (vehicles.findByCarrierCompanyIdOrderByPlate(scope.carrierId()).stream()
                .noneMatch(v -> v.getStatus() != VehicleStatus.RETIRED)) {
            missing.add("VEHICLE");
        }
        if (drivers.findByCarrierCompanyIdOrderByName(scope.carrierId()).stream()
                .noneMatch(d -> d.getStatus() == DriverStatus.ACTIVE)) {
            missing.add("DRIVER");
        }
        if (!missing.isEmpty()) {
            throw new ValidationException(NOT_READY, "Self delivery needs a depot, a vehicle and an active driver")
                    .withProperty("missing", missing);
        }
    }

    private static long versionOf(SelfDeliverySettingsEn r) {
        return r.getVersion() == null ? 0 : r.getVersion();
    }

    private static SelfDeliverySettingsEn defaults(UUID carrierId) {
        SelfDeliverySettingsEn row = new SelfDeliverySettingsEn();
        row.setCarrierCompanyId(carrierId);
        return row;
    }

    private static SelfDeliveryView toView(SelfDeliverySettingsEn r) {
        return new SelfDeliveryView(r.isEnabled(), r.getDepotCode().isBlank() ? null : r.getDepotCode(), r.getRadiusKm(),
                r.getBasePriceNet().toPlainString(), r.getPricePerKmNet().toPlainString(), r.getLeadDays(),
                versionOf(r), r.getUpdatedAt() == null ? null : r.getUpdatedAt().toString(), r.getUpdatedBy());
    }

    private static Map<String, Object> fields(SelfDeliverySettingsEn r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", r.isEnabled());
        m.put("depotCode", r.getDepotCode().isBlank() ? null : r.getDepotCode());
        m.put("radiusKm", r.getRadiusKm());
        m.put("basePriceNet", r.getBasePriceNet().toPlainString());
        m.put("pricePerKmNet", r.getPricePerKmNet().toPlainString());
        m.put("leadDays", r.getLeadDays());
        return m;
    }

    // ------------------------------------------------------------------------------------------- offer

    @Override
    @Transactional(readOnly = true)
    public Optional<SellerOffer> offer(UUID sellerCompanyId, UUID pickupWarehouseId, double dropLat, double dropLng) {
        return offer(sellerCompanyId, pickupWarehouseId, new GeoPoint(dropLat, dropLng));
    }

    /**
     * Enabled, {@code TRANSPORT} in the projection and the drop-off at most {@code radiusKm} (straight line, whole metres,
     * inclusive) from the depot. Price {@code base + perKm × km}, km = matrix depot → pickup point → drop-off.
     */
    @Transactional(readOnly = true)
    public Optional<SellerOffer> offer(UUID sellerCompanyId, UUID pickupWarehouseId, GeoPoint dropOff) {
        if (sellerCompanyId == null || dropOff == null) {
            return Optional.empty();
        }
        Optional<SelfDeliverySettingsEn> row = settings.findById(sellerCompanyId).filter(SelfDeliverySettingsEn::isEnabled);
        if (row.isEmpty() || !entitlements.transportEnabled(sellerCompanyId)) {
            return Optional.empty();
        }
        SelfDeliverySettingsEn s = row.get();
        Optional<DepotEn> depot = depots.findByCarrierCompanyIdAndCode(sellerCompanyId, s.getDepotCode());
        if (depot.isEmpty()) {
            return Optional.empty();
        }
        GeoPoint depotPoint = new GeoPoint(depot.get().getLat(), depot.get().getLng());
        long straightMetres = Math.round(GeoPoint.haversineMeters(depotPoint, dropOff));
        if (straightMetres > s.getRadiusKm() * 1000L) {
            return Optional.empty();
        }
        Optional<PickupPointEn> pickup = pickupPoint(sellerCompanyId, pickupWarehouseId);
        List<GeoPoint> route = new ArrayList<>(List.of(depotPoint));
        pickup.ifPresent(p -> route.add(new GeoPoint(p.getLat(), p.getLng())));
        route.add(dropOff);
        DistanceMatrix matrix = routing.matrix("car", route);
        double km = 0;
        double minutes = 0;
        for (int i = 0; i < route.size() - 1; i++) {
            km += matrix.km(i, i + 1);
            minutes += matrix.minutes(i, i + 1);
        }
        BigDecimal kmDecimal = BigDecimal.valueOf(km).setScale(3, RoundingMode.HALF_UP);
        BigDecimal price = s.getBasePriceNet().add(s.getPricePerKmNet().multiply(kmDecimal)).setScale(2, RoundingMode.HALF_UP);
        String name = pickup.map(PickupPointEn::getCompanyName).orElse(null);
        return Optional.of(new SellerOffer(price, kmDecimal, name, s.getDepotCode(), (int) Math.round(minutes),
                s.getLeadDays(), matrix.source().name()));
    }

    @Override
    @Transactional
    public Optional<Map<String, Object>> quote(UUID seller, UUID pickupWarehouseId, double dropLat, double dropLng) {
        return offer(seller, pickupWarehouseId, new GeoPoint(dropLat, dropLng)).map(o -> sellerQuote(seller, o));
    }

    /** The seller carries the goods itself (WS-6 §5.12): the quote row names the seller as carrier. */
    private Map<String, Object> sellerQuote(UUID seller, SellerOffer offer) {
        Instant now = clock.instant();
        Money price = Money.of(offer.priceNet().setScale(2, RoundingMode.HALF_UP).toPlainString(), Money.PLN);
        Map<String, Object> breakdown = new LinkedHashMap<>();
        breakdown.put("mode", DeliveryMode.SELLER.name());
        breakdown.put("distanceKm", offer.km());
        breakdown.put("totalMin", offer.minutes());
        breakdown.put("priceNet", price);

        DeliveryQuoteEn q = new DeliveryQuoteEn();
        q.setId(UUID.randomUUID());
        q.setSellerCompanyId(seller);
        q.setCarrierCompanyId(seller);
        q.setDeliveryMode(DeliveryMode.SELLER);
        q.setVehicleTypeCode("OWN");
        q.setDepotCode(offer.depotCode());
        q.setKm(offer.km().doubleValue());
        q.setMinutes(offer.minutes());
        q.setSoloCost(offer.priceNet());
        q.setPriceNet(offer.priceNet());
        q.setBreakdown(json.write(breakdown));
        q.setValidUntil(now.plus(Duration.ofMinutes(30)));
        q.setCreatedAt(now);
        quotes.save(q);

        LocalDate earliest = TimeSupport.today(clock);
        for (int i = 0; i < Math.max(0, offer.leadDays()); i++) {
            earliest = TimeSupport.nextWorkday(earliest);
        }
        Map<String, Object> carrier = new LinkedHashMap<>();
        carrier.put("mode", DeliveryMode.SELLER.name());
        carrier.put("companyId", seller);
        carrier.put("name", offer.companyName());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("quoteId", q.getId());
        result.put("priceNet", price);
        result.put("soloCostNet", price);
        result.put("vehicleType", "OWN");
        result.put("quoteSource", offer.matrixSource());
        result.put("matrixSource", offer.matrixSource());
        result.put("km", q.getKm());
        result.put("transitMinutes", offer.minutes());
        result.put("depot", offer.depotCode());
        result.put("breakdown", breakdown);
        result.put("validUntil", q.getValidUntil());
        result.put("earliestDeliveryDate", earliest.toString());
        result.put("carrier", carrier);
        return result;
    }

    private Optional<PickupPointEn> pickupPoint(UUID seller, UUID warehouseId) {
        Optional<PickupPointEn> byId = warehouseId == null ? Optional.empty()
                : pickupPoints.findById(warehouseId).filter(p -> seller.equals(p.getOwnerCompanyId()));
        return byId.or(() -> pickupPoints.findByOwnerCompanyIdOrderByCode(seller).stream().findFirst());
    }
}
