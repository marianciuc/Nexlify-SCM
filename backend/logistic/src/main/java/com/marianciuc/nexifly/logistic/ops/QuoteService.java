package com.marianciuc.nexifly.logistic.ops;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DeliveryQuoteEn;
import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.repo.DeliveryQuoteRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.load.HuSpec;
import com.marianciuc.nexifly.logistic.load.LoadResult;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.routing.Gazetteer;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.tariff.SoloCostEstimator;
import com.marianciuc.nexifly.logistic.tariff.TariffCalculator;
import com.marianciuc.nexifly.logistic.tariff.TariffService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Checkout delivery quote without VRP (vault 21 §7, ADR-025): C_solo for the smallest feasible vehicle from the
 * nearest depot, P = C_solo · (1 + m) · (1 − d_share · ŝ), valid 30 min; referenced later by
 * {@code CreateShipments.quoteId}. Contract with the orders lane:
 * {@code {sellerCompanyId, buyerCompanyId, pickupWarehouseId, lines[{offerId, qty, weightKg}], dropOff{locationId},
 * totalWeightKg}} → {@code {quoteId, priceNet, soloCostNet, vehicleType, quoteSource, matrixSource, transitMinutes, breakdown, …}}
 * ({@code transitMinutes} includes mandatory driver breaks, vault 38 §2).
 */
@Service
public class QuoteService {

    private final DeliveryQuoteRepository quotes;
    private final PickupPointRepository pickupPoints;
    private final ShipmentRepository shipments;
    private final VehicleTypeRepository types;
    private final DepotRepository depots;
    private final SoloCostEstimator estimator;
    private final TariffService tariff;
    private final Gazetteer gazetteer;
    private final LogisticsProperties props;
    private final Json json;
    private final Clock clock;

    public QuoteService(DeliveryQuoteRepository quotes, PickupPointRepository pickupPoints, ShipmentRepository shipments,
                        VehicleTypeRepository types, DepotRepository depots, SoloCostEstimator estimator,
                        TariffService tariff, Gazetteer gazetteer, LogisticsProperties props, Json json, Clock clock) {
        this.quotes = quotes;
        this.pickupPoints = pickupPoints;
        this.shipments = shipments;
        this.types = types;
        this.depots = depots;
        this.estimator = estimator;
        this.tariff = tariff;
        this.gazetteer = gazetteer;
        this.props = props;
        this.json = json;
        this.clock = clock;
    }

    @Transactional
    public Map<String, Object> quote(JsonNode req) {
        UUID seller = uuid(req.path("sellerCompanyId"));
        UUID buyer = uuid(req.path("buyerCompanyId"));
        UUID warehouseId = uuid(req.path("pickupWarehouseId"));
        PickupPointEn pickup = warehouseId == null ? null : pickupPoints.findById(warehouseId).orElse(null);
        if (pickup == null && seller != null) {
            pickup = pickupPoints.findByOwnerCompanyIdOrderByCode(seller).stream().findFirst().orElse(null);
        }
        GeoPoint from = pickup == null ? Gazetteer.POLAND_CENTRE : new GeoPoint(pickup.getLat(), pickup.getLng());
        boolean estimated = pickup == null;

        JsonNode dropOff = req.path("dropOff");
        GeoPoint to;
        if (dropOff.path("lat").isNumber() && (dropOff.path("lon").isNumber() || dropOff.path("lng").isNumber())) {
            to = new GeoPoint(dropOff.path("lat").asDouble(),
                    dropOff.has("lon") ? dropOff.path("lon").asDouble() : dropOff.path("lng").asDouble());
        } else {
            UUID locationId = uuid(dropOff.path("locationId"));
            to = gazetteer.geocode(dropOff.path("address").asString(""))
                    .or(() -> locationId == null ? java.util.Optional.empty()
                            : shipments.findFirstByDropoffLocationIdOrderByCreatedAtDesc(locationId)
                            .map(s -> new GeoPoint(s.getDropoffLat(), s.getDropoffLng())))
                    .or(() -> buyer == null ? java.util.Optional.empty()
                            : shipments.findFirstByBuyerCompanyIdOrderByCreatedAtDesc(buyer)
                            .map(s -> new GeoPoint(s.getDropoffLat(), s.getDropoffLng())))
                    .orElse(null);
            if (to == null) {
                to = Gazetteer.POLAND_CENTRE;
                estimated = true;
            }
        }

        // WS-6 §5.12: "Dostawa własna" - the seller's own fleet, when the cart allows it and the addresses are known.
        if (!estimated && sellerOffers != null && seller != null && req.path("allowSellerCarrier").asBoolean(false)) {
            java.util.Optional<Map<String, Object>> own = sellerOffers.quote(seller, warehouseId, to.lat(), to.lng());
            if (own.isPresent()) {
                return own.get();
            }
        }
        double weight = req.path("totalWeightKg").asDouble(0);
        if (weight <= 0) {
            for (JsonNode line : req.path("lines")) {
                weight += line.path("weightKg").asDouble(0);
            }
        }
        LoadResult load = loadByWeight(Math.max(1, weight));
        var est = estimator.estimate(load, load.units().size(), from, to, types.findAllByOrderBySortOrder(),
                depots.findByCarrierCompanyIdOrderByCode(props.platformCarrierId()));
        BigDecimal s = tariff.forecastFill(props.platformCarrierId());
        BigDecimal price = TariffCalculator.price(est.cost(), tariff.margin(), tariff.dShare(), s);
        Instant now = clock.instant();
        Map<String, Object> breakdown = breakdown(est, load.units().size(), weight, tariff.margin(), tariff.dShare(), s,
                price);

        DeliveryQuoteEn q = new DeliveryQuoteEn();
        q.setId(UUID.randomUUID());
        q.setSellerCompanyId(seller);
        q.setCarrierCompanyId(props.platformCarrierId());
        q.setDeliveryMode(com.marianciuc.nexifly.logistic.domain.Enums.DeliveryMode.PLATFORM);
        q.setVehicleTypeCode(est.type().getCode());
        q.setDepotCode(est.depot().getCode());
        q.setKm(est.km());
        q.setMinutes((int) Math.round(est.totalMinutes()));
        q.setSoloCost(est.cost());
        q.setPriceNet(price);
        q.setBreakdown(json.write(breakdown));
        q.setValidUntil(now.plus(Duration.ofMinutes(30)));
        q.setCreatedAt(now);
        quotes.save(q);

        LocalDate today = TimeSupport.today(clock);
        LocalTime cutOff = LocalTime.parse(props.planning().cutOff());
        LocalDate earliest = now.atZone(TimeSupport.ZONE).toLocalTime().isBefore(cutOff)
                ? TimeSupport.nextWorkday(today) : TimeSupport.nextWorkday(TimeSupport.nextWorkday(today));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("quoteId", q.getId());
        result.put("priceNet", LogisticsEventPublisher.money(price));
        result.put("soloCostNet", LogisticsEventPublisher.money(est.cost()));
        result.put("vehicleType", est.type().getCode());
        // Actual source of the matrix used (GraphHopper may be enabled but down → FALLBACK, vault 21 §3.4).
        String source = estimated ? MatrixSource.FALLBACK.name() : est.matrixSource().name();
        result.put("quoteSource", source);
        result.put("matrixSource", source);
        result.put("km", est.km());
        result.put("transitMinutes", (int) Math.round(est.totalMinutes()));
        result.put("depot", est.depot().getCode());
        result.put("breakdown", breakdown);
        result.put("validUntil", q.getValidUntil());
        result.put("earliestDeliveryDate", earliest.toString());
        result.put("carrier", Map.of("mode", "PLATFORM"));
        return result;
    }

    /**
     * Quote breakdown (vault 38 §2.3): vehicle, load, distance, every time component incl. mandatory breaks,
     * C_solo split into fixed / distance / time (time = driving + service + breaks), tariff parameters, margin and
     * consolidation discount.
     */
    public static Map<String, Object> breakdown(SoloCostEstimator.Estimate est, int handlingUnits, double weightKg,
                                                BigDecimal m, BigDecimal dShare, BigDecimal sHat, BigDecimal price) {
        BigDecimal fixed = est.type().getFixedCost().setScale(2, RoundingMode.HALF_UP);
        BigDecimal distance = est.type().getRatePerKm().multiply(BigDecimal.valueOf(est.km()))
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal time = est.cost().subtract(fixed).subtract(distance);
        BigDecimal withMargin = est.cost().multiply(BigDecimal.ONE.add(m)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal factor = BigDecimal.ONE.add(m).multiply(BigDecimal.ONE.subtract(dShare.multiply(TariffCalculator.clamp(sHat))));

        Map<String, Object> costSolo = new LinkedHashMap<>();
        costSolo.put("fixed", LogisticsEventPublisher.money(fixed));
        costSolo.put("distance", LogisticsEventPublisher.money(distance));
        costSolo.put("time", LogisticsEventPublisher.money(time));
        costSolo.put("total", LogisticsEventPublisher.money(est.cost()));
        Map<String, Object> tariffPart = new LinkedHashMap<>();
        tariffPart.put("m", m);
        tariffPart.put("dShare", dShare);
        tariffPart.put("sHat", sHat);
        tariffPart.put("factor", factor.stripTrailingZeros());

        Map<String, Object> b = new LinkedHashMap<>();
        b.put("vehicleType", est.type().getCode());
        b.put("handlingUnits", handlingUnits);
        b.put("weightKg", Math.round(weightKg * 10) / 10.0);
        b.put("distanceKm", est.km());
        b.put("driveMin", (int) Math.round(est.driveMinutes()));
        b.put("loadMin", (int) Math.round(est.loadMinutes()));
        b.put("unloadMin", (int) Math.round(est.unloadMinutes()));
        b.put("checkInMin", (int) Math.round(est.checkInMinutes()));
        b.put("breakMin", (int) Math.round(est.breakMinutes()));
        b.put("totalMin", (int) Math.round(est.totalMinutes()));
        b.put("withinDailyLimits", est.withinDailyLimits());
        b.put("costSolo", costSolo);
        b.put("tariff", tariffPart);
        b.put("margin", LogisticsEventPublisher.money(withMargin.subtract(est.cost())));
        b.put("consolidationDiscount", LogisticsEventPublisher.money(withMargin.subtract(price)));
        return b;
    }

    /** Weight-only load (the quote has no packaging): parcels ≤ 150 kg, else EUR pallets of ≤ 600 kg. */
    static LoadResult loadByWeight(double weightKg) {
        List<HuSpec> units = new ArrayList<>();
        if (weightKg <= 150) {
            units.add(new HuSpec(HuKind.PARCELS, 600, 400, 600, weightKg, false, 1));
        } else {
            int n = (int) Math.ceil(weightKg / 600.0);
            for (int i = 0; i < n; i++) {
                units.add(new HuSpec(HuKind.EUR, 1200, 800, 1400, Math.round(weightKg / n * 10) / 10.0, false, 1));
            }
        }
        return LoadResult.of(units);
    }

    private static UUID uuid(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        try {
            return UUID.fromString(node.asString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private com.marianciuc.nexifly.logistic.domain.SellerOffers sellerOffers;

    /** Setter-injected: the constructor signature is recorded in the T-ARCH-01 freeze store (WS-6 §5.12). */
    @org.springframework.beans.factory.annotation.Autowired
    void setSellerOffers(com.marianciuc.nexifly.logistic.domain.SellerOffers sellerOffers) {
        this.sellerOffers = sellerOffers;
    }
}
