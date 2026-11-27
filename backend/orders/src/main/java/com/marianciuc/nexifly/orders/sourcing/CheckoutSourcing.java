package com.marianciuc.nexifly.orders.sourcing;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.orders.delivery.DeliveryQuoteService;
import com.marianciuc.nexifly.orders.domain.OrderErrors;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryQuoteEn;
import com.marianciuc.nexifly.orders.pricing.PricedLine;
import com.marianciuc.nexifly.orders.web.Views;

/**
 * BL-57 at checkout (vault 39 §2.1, note 08 §4.1): asks inventory for the sourcing options of every seller, quotes
 * every option at logistic (one quote per warehouse = per shipment), ranks them ({@link SourcingRanker}) and stores
 * the chosen one with its allocation. Without options (inventory down, no subset covers the lines) the seller gets
 * the plain ADR-012 quote and inventory decides at reservation. Prices always come from logistic/server tariff.
 */
@Service
public class CheckoutSourcing {

    private final SourcingCatalog catalog;
    private final DeliveryQuoteService delivery;

    public CheckoutSourcing(SourcingCatalog catalog, DeliveryQuoteService delivery) {
        this.catalog = catalog;
        this.delivery = delivery;
    }

    /** One inventory call for all lines of the checkout (inventory groups them by seller). */
    public Map<UUID, List<SourcingCatalog.Candidate>> options(List<PricedLine> priced, Views.DeliveryLocation location) {
        Map<String, Integer> qty = new LinkedHashMap<>();
        priced.forEach(p -> qty.merge(p.offer().id(), p.quantity(), Integer::sum));
        List<SourcingCatalog.Line> lines = qty.entrySet().stream()
                .map(e -> new SourcingCatalog.Line(e.getKey(), e.getValue())).toList();
        return catalog.options(lines, location == null ? null : location.lat(), location == null ? null : location.lon());
    }

    /**
     * Sourcing + quote of one seller group in one call, for the order paths outside the checkout cart (T3 submit of
     * an imported draft, ERP import, RFQ award): the same {@link #options} / {@link SourcingRanker} as checkout.
     */
    public DeliveryQuoteEn quoteSeller(UUID buyer, UUID seller, String locationId, Views.DeliveryLocation location,
                                       List<PricedLine> lines, LocalDate requiredBy) {
        Map<UUID, List<SourcingCatalog.Candidate>> all = options(lines, location);
        return quote(buyer, seller, locationId, location, lines, all.get(seller), requiredBy);
    }

    /** Quote of one seller group: ranked sourcing option, or the plain quote when there is no option. */
    public DeliveryQuoteEn quote(UUID buyer, UUID seller, String locationId, Views.DeliveryLocation location,
                                 List<PricedLine> lines, List<SourcingCatalog.Candidate> candidates,
                                 LocalDate requiredBy) {
        String loc = locationId == null ? "" : locationId;
        Map<String, Integer> need = lines.stream()
                .collect(Collectors.toMap(l -> l.offer().id(), PricedLine::quantity, Integer::sum, LinkedHashMap::new));
        List<SourcingRanker.Evaluated> evaluated = new ArrayList<>();
        for (SourcingCatalog.Candidate c : candidates == null ? List.<SourcingCatalog.Candidate>of() : candidates) {
            if (!coversExactly(c, need)) continue;
            List<SourcingRanker.Leg> legs = new ArrayList<>();
            for (SourcingCatalog.Warehouse w : c.warehouses()) {
                Map<String, Integer> qtyHere = c.allocation().stream()
                        .filter(a -> w.warehouseId().equals(a.warehouseId()))
                        .collect(Collectors.toMap(SourcingCatalog.Allocation::offerId, SourcingCatalog.Allocation::qty,
                                Integer::sum));
                if (qtyHere.isEmpty()) continue;
                legs.add(delivery.leg(buyer, seller, loc, location == null ? null : location.lat(),
                        location == null ? null : location.lon(), w.warehouseId(), w.code(), lines, qtyHere,
                        w.distanceKm()));
            }
            if (!legs.isEmpty()) evaluated.add(new SourcingRanker.Evaluated(c, legs));
        }
        if (evaluated.isEmpty()) {
            DeliveryQuoteEn q = delivery.quote(buyer, seller, loc, location == null ? null : location.lat(),
                    location == null ? null : location.lon(), lines, pickupDistance(lines, candidates));
            if (requiredBy != null && q.getEarliestDate().isAfter(requiredBy)) throw unreachable(requiredBy, q.getEarliestDate());
            return q;
        }
        try {
            return delivery.saveSourced(buyer, seller, loc, SourcingRanker.rank(evaluated, requiredBy));
        } catch (SourcingRanker.DateUnreachable e) {
            throw unreachable(requiredBy, e.nearest());
        }
    }

    /**
     * Straight-line pickup distance for the fallback tariff of a plain quote: the offer's suggested warehouse if
     * inventory reported it, else the nearest known warehouse of the seller; {@code null} when unknown.
     */
    static Double pickupDistance(List<PricedLine> lines, List<SourcingCatalog.Candidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return null;
        Map<String, Double> byId = new LinkedHashMap<>();
        candidates.forEach(c -> c.warehouses().forEach(w -> {
            if (w.distanceKm() != null) byId.putIfAbsent(w.warehouseId(), w.distanceKm());
        }));
        for (PricedLine l : lines) {
            Double d = byId.get(l.offer().warehouseId());
            if (d != null) return d;
        }
        return byId.values().stream().min(Double::compare).orElse(null);
    }

    /** Server-side guard: an option must allocate exactly the ordered quantities (never more, never less). */
    static boolean coversExactly(SourcingCatalog.Candidate c, Map<String, Integer> need) {
        Map<String, Integer> got = c.allocation().stream().filter(a -> a.qty() > 0)
                .collect(Collectors.toMap(SourcingCatalog.Allocation::offerId, SourcingCatalog.Allocation::qty, Integer::sum));
        return got.equals(need);
    }

    private static RuntimeException unreachable(LocalDate requiredBy, LocalDate nearest) {
        return OrderErrors.unprocessable(OrderErrors.DELIVERY_DATE_UNREACHABLE,
                "Delivery by " + requiredBy + " is not reachable; nearest date " + nearest);
    }
}
