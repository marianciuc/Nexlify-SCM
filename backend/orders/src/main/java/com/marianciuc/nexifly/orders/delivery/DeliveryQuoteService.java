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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryQuoteEn;
import com.marianciuc.nexifly.orders.messaging.Json;
import com.marianciuc.nexifly.orders.pricing.PricedLine;
import com.marianciuc.nexifly.orders.repository.DeliveryQuoteRepository;
import com.marianciuc.nexifly.orders.web.Views;

import tools.jackson.databind.JsonNode;

/**
 * Delivery quote per seller group (note 08 §4, note 35 §6). Asks logistic ({@code POST /api/v1/logistics/quotes},
 * 2 s); on timeout/error uses the fallback tariff {@code C_solo = 250 + km × 2.30 + h × 65},
 * {@code P = C_solo × 0.9625} with an estimated 90 km / 2.5 h leg ({@code fallback = true}).
 * Quotes are stored for 30 min so checkout can detect a changed price (409 DELIVERY_QUOTE_CHANGED).
 */
@Service
public class DeliveryQuoteService {

    private static final Logger log = LoggerFactory.getLogger(DeliveryQuoteService.class);
    private static final BigDecimal FALLBACK_KM = new BigDecimal("90");
    private static final BigDecimal FALLBACK_HOURS = new BigDecimal("2.5");

    private final DeliveryQuoteRepository quotes;
    private final OrdersProperties props;
    private final RestClient http;
    private final Clock clock;

    public DeliveryQuoteService(DeliveryQuoteRepository quotes, OrdersProperties props, InternalRestClients clients,
                                Clock clock) {
        this.quotes = quotes;
        this.props = props;
        this.http = clients.forService(props.logisticsUrl());
        this.clock = clock;
    }

    /** Computes and stores a fresh quote for one seller group. */
    public DeliveryQuoteEn quote(UUID buyerCompanyId, UUID sellerCompanyId, String locationId, List<PricedLine> lines) {
        Instant now = clock.instant();
        double weight = lines.stream().mapToDouble(l -> l.offer().weightKg() * l.quantity()).sum();
        LocalDate earliest = earliestDate(lines);
        DeliveryQuoteEn q = fromLogistics(buyerCompanyId, sellerCompanyId, locationId, lines, weight).orElseGet(() -> {
            BigDecimal solo = new BigDecimal("250").add(FALLBACK_KM.multiply(new BigDecimal("2.30")))
                    .add(FALLBACK_HOURS.multiply(new BigDecimal("65")));
            DeliveryQuoteEn f = new DeliveryQuoteEn();
            f.setSoloCostNet(solo.setScale(2, RoundingMode.HALF_UP));
            f.setPriceNet(solo.multiply(new BigDecimal("0.9625")).setScale(2, RoundingMode.HALF_UP));
            f.setVehicle(vehicleFor(weight));
            f.setFallback(true);
            return f;
        });
        q.setId(q.getId() == null ? UUID.randomUUID() : q.getId());
        q.setBuyerCompanyId(buyerCompanyId);
        q.setSellerCompanyId(sellerCompanyId);
        q.setLocationId(locationId);
        q.setEarliestDate(earliest);
        q.setValidUntil(now.plus(props.quoteValidity()));
        q.setCreatedAt(now);
        return quotes.save(q);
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
                q.isFallback() ? "Trasa szacunkowa · ~90 km" : "Trasa GraphHopper",
                q.isFallback() ? "Linia prosta × 1,3 (szacunek)" : "GraphHopper",
                money(solo), "", "", q.isFallback() ? "0,9625" : "", money(savings), pct);
        return new Views.SellerDeliveryQuote(q.getId().toString(), q.getSellerCompanyId().toString(), sellerName,
                sellerCity, linesCount, q.getVehicle(), q.getEarliestDate().toString(), windows, windows.get(1).id(),
                money(q.getPriceNet()), q.isFallback(), q.getValidUntil(), details);
    }

    /** Four 4-hour windows over two days; window id = {@code <quoteId>|<date>|<startHour>}. */
    public List<Views.DeliveryWindow> windows(DeliveryQuoteEn q) {
        List<Views.DeliveryWindow> out = new ArrayList<>();
        for (int day = 0; day < 2; day++) {
            LocalDate d = q.getEarliestDate().plusDays(day);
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

    private Optional<DeliveryQuoteEn> fromLogistics(UUID buyer, UUID seller, String locationId, List<PricedLine> lines,
                                                    double weight) {
        if (!props.logisticsQuotesEnabled()) return Optional.empty();
        try {
            Map<String, Object> body = Map.of(
                    "sellerCompanyId", seller,
                    "buyerCompanyId", buyer,
                    "pickupWarehouseId", lines.stream().map(l -> l.offer().warehouseId()).filter(w -> w != null)
                            .findFirst().orElse(""),
                    "lines", lines.stream().map(l -> Map.of("offerId", l.offer().id(), "qty", l.quantity(),
                            "weightKg", l.offer().weightKg())).toList(),
                    "dropOff", Map.of("locationId", locationId),
                    "totalWeightKg", weight);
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
