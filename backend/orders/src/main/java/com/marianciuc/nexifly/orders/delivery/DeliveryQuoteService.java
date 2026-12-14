package com.marianciuc.nexifly.orders.delivery;

import static com.marianciuc.nexifly.orders.web.Views.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryModes;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryQuoteEn;
import com.marianciuc.nexifly.orders.support.Json;
import com.marianciuc.nexifly.orders.pricing.PricedLine;
import com.marianciuc.nexifly.orders.repository.DeliveryQuoteRepository;
import com.marianciuc.nexifly.orders.web.Views;

import com.marianciuc.nexifly.orders.sourcing.SourcingRanker;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Delivery quote per seller group (note 08 §4, note 35 §6). Asks logistic ({@code POST /api/v1/logistics/quotes},
 * 2 s); on timeout/error uses the orders fallback tariff ({@link FallbackTariff}: Haversine × 1,3 × vehicle rate,
 * {@code P = C_solo × 0.9625}, {@code fallback = true}).
 * Quotes are stored for 30 min so checkout can detect a changed price (409 DELIVERY_QUOTE_CHANGED).
 */
@Service
public class DeliveryQuoteService {

    private static final Logger log = LoggerFactory.getLogger(DeliveryQuoteService.class);

    /**
     * WS-6 §5.12: bound by checkout around the quote of one cart group ({@link #cartGroup}). Only inside it may
     * logistic answer with the seller's own fleet; every other path (RFQ award, split award, ERP import, draft
     * submit, re-quote, offer comparison) runs unbound and never sends {@code allowSellerCarrier}.
     */
    private static final ScopedValue<CartGroup> CART_GROUP = ScopedValue.newInstance();

    /** The legs of the bound cart group that logistic gave to the seller's fleet (leg instance → its quote). */
    private static final class CartGroup {
        private final Map<Object, DeliveryQuoteEn> sellerLegs = new IdentityHashMap<>();
    }

    private final DeliveryQuoteRepository quotes;
    private final OrdersProperties props;
    private final RestClient http;
    private final Clock clock;
    private final JsonMapper json;

    public DeliveryQuoteService(DeliveryQuoteRepository quotes, OrdersProperties props, InternalRestClients clients,
                                Clock clock, JsonMapper json) {
        this.quotes = quotes;
        this.props = props;
        this.http = clients.forServiceAsSystem(props.logisticsUrl()); // soloCostNet: SYSTEM_INTERNAL only
        this.clock = clock;
        this.json = json;
    }

    /**
     * Runs the quote of one cart group (checkout quote / place, WS-6 §5.12) so the seller's own fleet may carry it:
     * the plain quote and a sourcing option shipping the whole group from one warehouse; never a split option.
     */
    public static <T> T cartGroup(Supplier<T> quote) {
        return ScopedValue.where(CART_GROUP, new CartGroup()).call(quote::get);
    }

    /** Computes and stores a fresh quote for one seller group (pickup distance unknown). */
    public DeliveryQuoteEn quote(UUID buyerCompanyId, UUID sellerCompanyId, String locationId, List<PricedLine> lines) {
        return quote(buyerCompanyId, sellerCompanyId, locationId, null, null, lines, null);
    }

    /**
     * Computes and stores a fresh quote for one seller group.
     *
     * @param straightLineKm Haversine pickup → drop-off (inventory sourcing data) for the {@link FallbackTariff};
     *                       {@code null} = unknown
     */
    public DeliveryQuoteEn quote(UUID buyerCompanyId, UUID sellerCompanyId, String locationId, Double lat, Double lon,
                                 List<PricedLine> lines, Double straightLineKm) {
        return quote(buyerCompanyId, sellerCompanyId, locationId, lat, lon, lines, straightLineKm,
                CART_GROUP.isBound());
    }

    /**
     * As {@link #quote(UUID, UUID, String, Double, Double, List, Double)}; {@code allowSellerCarrier} = the quote of
     * a cart group (WS-6 §5.12): logistic may answer with the seller's own fleet ({@code carrier.mode = SELLER}).
     */
    private DeliveryQuoteEn quote(UUID buyerCompanyId, UUID sellerCompanyId, String locationId, Double lat, Double lon,
                                  List<PricedLine> lines, Double straightLineKm, boolean allowSellerCarrier) {
        Instant now = clock.instant();
        double weight = lines.stream().mapToDouble(l -> l.offer().weightKg() * l.quantity()).sum();
        LocalDate earliest = earliestDate(lines);
        String warehouseId = lines.stream().map(l -> l.offer().warehouseId()).filter(w -> w != null)
                .findFirst().orElse("");
        DeliveryQuoteEn q = fromLogistics(buyerCompanyId, sellerCompanyId, locationId, lat, lon, warehouseId, lines,
                null, weight, allowSellerCarrier).orElseGet(() -> fallback(weight, straightLineKm));
        q.setId(q.getId() == null ? UUID.randomUUID() : q.getId());
        q.setBuyerCompanyId(buyerCompanyId);
        q.setSellerCompanyId(sellerCompanyId);
        q.setLocationId(locationId);
        q.setEarliestDate(earliest);
        q.setValidUntil(now.plus(props.quoteValidity()));
        q.setCreatedAt(now);
        return quotes.save(q);
    }

    /**
     * One shipment of a sourcing option (vault 39 §2.1 step 2): a logistic quote from {@code warehouseId} for the
     * allocated quantities (fallback tariff when logistic is unavailable). Not stored; the chosen option is stored
     * by {@link #saveSourced}.
     */
    public SourcingRanker.Leg leg(UUID buyerCompanyId, UUID sellerCompanyId, String locationId, Double lat, Double lon,
                                  String warehouseId, String warehouseCode, List<PricedLine> lines,
                                  Map<String, Integer> qtyByOffer, Double straightLineKm) {
        boolean wholeGroup = CART_GROUP.isBound() && shipsWholeGroup(lines, qtyByOffer);
        DeliveryQuoteEn q = legQuote(buyerCompanyId, sellerCompanyId, locationId, lat, lon, warehouseId, lines,
                qtyByOffer, straightLineKm, wholeGroup);
        SourcingRanker.Leg leg = new SourcingRanker.Leg(warehouseId, warehouseCode, q.getSoloCostNet(), q.getPriceNet(),
                q.getEarliestDate(), q.getVehicle(), q.isFallback());
        if (DeliveryModes.isSeller(q.getDeliveryMode())) CART_GROUP.get().sellerLegs.put(leg, q);
        return leg;
    }

    /** A leg carrying every ordered unit of the group = the option ships from one warehouse (no split). */
    private static boolean shipsWholeGroup(List<PricedLine> lines, Map<String, Integer> qtyByOffer) {
        Map<String, Integer> need = new java.util.HashMap<>();
        lines.forEach(l -> need.merge(l.offer().id(), l.quantity(), Integer::sum));
        return need.entrySet().stream().allMatch(e -> e.getValue().equals(qtyByOffer.get(e.getKey())));
    }

    /** The seller-carried quote behind a one-shipment option of the bound cart group; {@code null} otherwise. */
    private static DeliveryQuoteEn sellerCarried(List<?> legs) {
        if (!CART_GROUP.isBound() || legs.size() != 1) return null;
        return CART_GROUP.get().sellerLegs.get(legs.getFirst());
    }

    /**
     * The quote behind one shipment of a sourcing option (not stored): price, {@code C_solo}, vehicle, fallback, ETA
     * as {@code earliestDate}; {@code allowSellerCarrier} only for the single-warehouse option of a cart group
     * (WS-6 §5.12) - then the id is logistic's quote id and {@code deliveryMode}/{@code carrierCompanyId} name the
     * seller when logistic chose its own fleet.
     */
    private DeliveryQuoteEn legQuote(UUID buyerCompanyId, UUID sellerCompanyId, String locationId, Double lat,
                                     Double lon, String warehouseId, List<PricedLine> lines,
                                     Map<String, Integer> qtyByOffer, Double straightLineKm,
                                     boolean allowSellerCarrier) {
        List<PricedLine> legLines = lines.stream().filter(l -> qtyByOffer.getOrDefault(l.offer().id(), 0) > 0).toList();
        double weight = legLines.stream().mapToDouble(l -> l.offer().weightKg() * qtyByOffer.get(l.offer().id())).sum();
        LocalDate[] logisticsEta = new LocalDate[1];
        DeliveryQuoteEn q = fromLogistics(buyerCompanyId, sellerCompanyId, locationId, lat, lon, warehouseId, legLines,
                qtyByOffer, weight, allowSellerCarrier).map(x -> {
                    logisticsEta[0] = x.getEarliestDate();
                    return x;
                }).orElseGet(() -> fallback(weight, straightLineKm));
        LocalDate eta = earliestDate(legLines);
        if (logisticsEta[0] != null && logisticsEta[0].isAfter(eta)) eta = logisticsEta[0];
        q.setEarliestDate(eta);
        return q;
    }

    /**
     * Stores the quote of the chosen sourcing option: price = Σ leg prices, {@code C_solo} = Σ, earliest date = the
     * option's ETA; keeps the chosen {@code preferredAllocation} (sent in ReserveStock at checkout) and the ranked
     * options for the response.
     */
    public DeliveryQuoteEn saveSourced(UUID buyerCompanyId, UUID sellerCompanyId, String locationId,
                                       SourcingRanker.Ranking ranking) {
        Instant now = clock.instant();
        SourcingRanker.Evaluated chosen = ranking.chosen();
        DeliveryQuoteEn q = new DeliveryQuoteEn();
        q.setId(UUID.randomUUID());
        q.setBuyerCompanyId(buyerCompanyId);
        q.setSellerCompanyId(sellerCompanyId);
        q.setLocationId(locationId);
        q.setPriceNet(chosen.price().setScale(2, RoundingMode.HALF_UP));
        q.setSoloCostNet(chosen.soloCost().setScale(2, RoundingMode.HALF_UP));
        q.setVehicle(String.join(" + ", chosen.legs().stream().map(SourcingRanker.Leg::vehicle).toList()));
        List<SourcingRanker.Leg> legs = chosen.legs();
        q.setFallback(legs.stream().anyMatch(SourcingRanker.Leg::fallback));
        // WS-6 §5.12: a one-shipment option the seller carries keeps logistic's quote id (CreateShipments.quoteId
        // reaches logistic's row naming the seller as carrier)
        DeliveryQuoteEn carried = sellerCarried(legs);
        if (carried != null) {
            q.setId(carried.getId());
            q.setDeliveryMode(DeliveryModes.SELLER);
            q.setCarrierCompanyId(carried.getCarrierCompanyId());
        }
        q.setEarliestDate(chosen.eta());
        q.setRequiredBy(ranking.requiredBy());
        q.setPreferredAllocation(json.writeValueAsString(chosen.candidate().allocation()));
        List<Views.SourcingOption> options = new ArrayList<>();
        for (SourcingRanker.Evaluated e : ranking.ordered()) {
            options.add(new Views.SourcingOption(options.size() + 1, e == chosen, ranking.onTime(e),
                    e.candidate().warehouses().stream()
                            .map(w -> new Views.SourcingWarehouse(w.warehouseId(), w.code(), w.name())).toList(),
                    e.legs().stream().map(l -> new Views.SourcingShipment(l.warehouseId(), l.warehouseCode(),
                            l.vehicle(), money(l.soloCostNet()), money(l.priceNet()), l.eta().toString(),
                            l.fallback())).toList(),
                    e.candidate().allocation().stream()
                            .map(a -> new Views.SourcingAllocation(a.warehouseId(), a.offerId(), a.qty())).toList(),
                    money(e.soloCost()), money(e.price()), e.eta().toString()));
        }
        q.setSourcingOptions(json.writeValueAsString(options));
        q.setValidUntil(now.plus(props.quoteValidity()));
        q.setCreatedAt(now);
        return quotes.save(q);
    }

    /**
     * Stores the re-quote of an order whose reservation fell back to ADR-012 (vault 39 §2.1 step 4): legs of the
     * actually reserved warehouses, {@code preferredAllocation} = the actual allocation, no ranked options.
     */
    public DeliveryQuoteEn saveRequote(UUID buyerCompanyId, UUID sellerCompanyId, String locationId,
                                       List<SourcingRanker.Leg> legs, String allocationJson) {
        Instant now = clock.instant();
        DeliveryQuoteEn q = new DeliveryQuoteEn();
        q.setId(UUID.randomUUID());
        q.setBuyerCompanyId(buyerCompanyId);
        q.setSellerCompanyId(sellerCompanyId);
        q.setLocationId(locationId);
        q.setPriceNet(legs.stream().map(SourcingRanker.Leg::priceNet).reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP));
        q.setSoloCostNet(legs.stream().map(SourcingRanker.Leg::soloCostNet).reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP));
        q.setVehicle(String.join(" + ", legs.stream().map(SourcingRanker.Leg::vehicle).toList()));
        q.setFallback(legs.stream().anyMatch(SourcingRanker.Leg::fallback));
        q.setEarliestDate(legs.stream().map(SourcingRanker.Leg::eta).max(java.util.Comparator.naturalOrder())
                .orElse(LocalDate.ofInstant(now, NexlifyTime.ZONE)));
        q.setPreferredAllocation(allocationJson);
        q.setValidUntil(now.plus(props.quoteValidity()));
        q.setCreatedAt(now);
        return quotes.save(q);
    }

    /** Chosen allocation of a stored quote ({@code ReserveStock.preferredAllocation}); empty without sourcing. */
    public List<Views.SourcingAllocation> preferredAllocation(DeliveryQuoteEn q) {
        if (q.getPreferredAllocation() == null || q.getPreferredAllocation().isBlank()) return List.of();
        return json.readValue(q.getPreferredAllocation(), new TypeReference<List<Views.SourcingAllocation>>() {
        });
    }

    private List<Views.SourcingOption> sourcingOptions(DeliveryQuoteEn q) {
        if (q.getSourcingOptions() == null || q.getSourcingOptions().isBlank()) return List.of();
        return json.readValue(q.getSourcingOptions(), new TypeReference<List<Views.SourcingOption>>() {
        });
    }

    /** {@link FallbackTariff}: Haversine × 1,3 × vehicle rate; the worked-example leg when the distance is unknown. */
    private static DeliveryQuoteEn fallback(double weight, Double straightLineKm) {
        FallbackTariff.Estimate e = FallbackTariff.estimate(weight, straightLineKm);
        if (!e.distanceKnown()) {
            log.info("fallback tariff without pickup distance: default {} km leg", e.roadKm());
        }
        DeliveryQuoteEn f = new DeliveryQuoteEn();
        f.setSoloCostNet(e.soloCostNet());
        f.setPriceNet(e.priceNet());
        f.setVehicle(e.vehicle() != null ? e.vehicle() : vehicleFor(weight));
        f.setFallback(true);
        return f;
    }

    public Optional<DeliveryQuoteEn> find(UUID quoteId) {
        return quotes.findById(quoteId);
    }

    public boolean isValid(DeliveryQuoteEn q) {
        return q.getValidUntil().isAfter(clock.instant());
    }

    /** Frontend {@code SellerDeliveryQuote}. */
    public Views.SellerDeliveryQuote view(DeliveryQuoteEn q, String sellerName, String sellerCity, int linesCount) {
        List<Views.DeliveryWindow> windows = windows(q);
        BigDecimal solo = q.getSoloCostNet();
        BigDecimal savings = solo.subtract(q.getPriceNet()).max(BigDecimal.ZERO);
        int pct = solo.signum() == 0 ? 0 : savings.multiply(new BigDecimal("100")).divide(solo, 0, RoundingMode.HALF_UP).intValue();
        Views.QuoteDetails details = new Views.QuoteDetails(linesCount + " poz.", q.getVehicle(),
                q.isFallback() ? "Trasa szacunkowa" : "Trasa GraphHopper",
                q.isFallback() ? "Linia prosta × 1,3 (szacunek)" : "GraphHopper",
                money(solo), "", "", q.isFallback() ? "0,9625" : "", money(savings), pct);
        return new Views.SellerDeliveryQuote(q.getId().toString(), q.getSellerCompanyId().toString(), sellerName,
                sellerCity, linesCount, q.getVehicle(), q.getEarliestDate().toString(), windows, windows.get(1).id(),
                money(q.getPriceNet()), q.isFallback(), q.getValidUntil(), details, sourcingOptions(q),
                Views.Delivery.of(q.getDeliveryMode(), sellerName));
    }

    /** Four 4-hour windows over two days; window id = {@code <quoteId>|<date>|<startHour>}. */
    public List<Views.DeliveryWindow> windows(DeliveryQuoteEn q) {
        List<Views.DeliveryWindow> out = new ArrayList<>();
        // Two delivery days: the earliest date and the next workday (no weekend windows, like earliestDate).
        LocalDate d = q.getEarliestDate();
        for (int day = 0; day < 2; day++) {
            if (day > 0) {
                d = d.plusDays(1);
                while (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) d = d.plusDays(1);
            }
            for (int hour : new int[] {8, 12}) {
                Instant start = d.atTime(LocalTime.of(hour, 0)).atZone(NexlifyTime.ZONE).toInstant();
                Instant end = d.atTime(LocalTime.of(hour + 4, 0)).atZone(NexlifyTime.ZONE).toInstant();
                out.add(new Views.DeliveryWindow(q.getId() + "|" + d + "|" + hour, start, end,
                        hour == 8 ? "Mid" : "Good", "0.00", true));
            }
        }
        return out;
    }

    /** Resolves a window id chosen by the buyer; unknown ids fall back to the default window. */
    public Instant[] resolveWindow(DeliveryQuoteEn q, String windowId) {
        List<Views.DeliveryWindow> all = windows(q);
        Views.DeliveryWindow w = all.stream().filter(x -> x.id().equals(windowId)).findFirst().orElseGet(() -> {
            if (windowId != null) {
                String[] parts = windowId.split("\\|");
                if (parts.length == 3) {
                    try {
                        LocalDate d = LocalDate.parse(parts[1]);
                        int h = Integer.parseInt(parts[2]);
                        if (!d.isBefore(q.getEarliestDate()) && (h == 8 || h == 12)) {
                            return new Views.DeliveryWindow(windowId,
                                    d.atTime(h, 0).atZone(NexlifyTime.ZONE).toInstant(),
                                    d.atTime(h + 4, 0).atZone(NexlifyTime.ZONE).toInstant(), "Good", "0.00", true);
                        }
                    } catch (RuntimeException ignored) {
                        // fall through to the default
                    }
                }
            }
            return all.get(1);
        });
        return new Instant[] {w.start(), w.end()};
    }

    private Optional<DeliveryQuoteEn> fromLogistics(UUID buyer, UUID seller, String locationId, Double lat, Double lon,
                                                    String warehouseId, List<PricedLine> lines,
                                                    Map<String, Integer> qtyByOffer, double weight,
                                                    boolean allowSellerCarrier) {
        if (!props.logisticsQuotesEnabled()) return Optional.empty();
        try {
            Map<String, Object> dropOff = new java.util.LinkedHashMap<>();
            dropOff.put("locationId", locationId);
            if (lat != null && lon != null) {
                dropOff.put("lat", lat);
                dropOff.put("lon", lon);
            }
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("sellerCompanyId", seller);
            body.put("buyerCompanyId", buyer);
            body.put("pickupWarehouseId", warehouseId == null ? "" : warehouseId);
            body.put("lines", lines.stream().map(l -> Map.of("offerId", l.offer().id(),
                    "qty", qtyByOffer == null ? l.quantity() : qtyByOffer.getOrDefault(l.offer().id(), 0),
                    "weightKg", l.offer().weightKg())).toList());
            body.put("dropOff", dropOff);
            body.put("totalWeightKg", weight);
            // WS-6 §5.12: only the cart group asks for "Dostawa własna"; other paths never send the key
            if (allowSellerCarrier) body.put("allowSellerCarrier", true);
            JsonNode r = http.post().uri("/api/v1/logistics/quotes")
                    .body(body).retrieve().body(JsonNode.class);
            BigDecimal price = r == null ? null : Json.money(r, "priceNet") != null ? Json.money(r, "priceNet") : Json.money(r, "price");
            if (price == null) return Optional.empty();
            DeliveryQuoteEn q = new DeliveryQuoteEn();
            UUID id = Json.uuid(r, "quoteId");
            q.setId(id);
            q.setPriceNet(price.setScale(2, RoundingMode.HALF_UP));
            BigDecimal solo = Json.money(r, "soloCostNet");
            q.setSoloCostNet(solo == null ? price : solo.setScale(2, RoundingMode.HALF_UP));
            q.setVehicle(Json.str(r, "vehicleType") != null ? Json.str(r, "vehicleType") : vehicleFor(weight));
            q.setFallback("FALLBACK".equals(Json.str(r, "quoteSource")));
            String eta = Json.str(r, "earliestDeliveryDate");
            if (eta != null && eta.length() >= 10) q.setEarliestDate(LocalDate.parse(eta.substring(0, 10)));
            JsonNode carrier = r.path("carrier");
            UUID carrierId = Json.uuid(carrier, "companyId");
            if (allowSellerCarrier && DeliveryModes.SELLER.equals(Json.str(carrier, "mode")) && id != null
                    && seller.equals(carrierId)) {
                q.setDeliveryMode(DeliveryModes.SELLER);
                q.setCarrierCompanyId(carrierId);
            }
            return Optional.of(q);
        } catch (RuntimeException e) {
            log.info("logistics quote unavailable, using fallback tariff: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private LocalDate earliestDate(List<PricedLine> lines) {
        LocalDate d = LocalDate.now(clock.withZone(NexlifyTime.ZONE)).plusDays(2);
        for (PricedLine l : lines) {
            if (l.offer().deliveryFrom() != null && l.offer().deliveryFrom().isAfter(d)) d = l.offer().deliveryFrom();
        }
        while (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) d = d.plusDays(1);
        return d;
    }

    private static String vehicleFor(double weightKg) {
        if (weightKg <= 1000) return "Kurier paletowy";
        if (weightKg <= 3500) return "Solo 7,5 t";
        return "Solo 12 t";
    }
}
