package com.marianciuc.nexifly.inventory.sourcing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import com.marianciuc.nexifly.inventory.saga.Allocator;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;

/**
 * {@code POST /api/v1/catalog/pricing/quote} sourcing part (vault 39 §2.1, ADR-033): per seller, up to three
 * warehouse subsets covering all lines by {@code available} with the line split. Availability counts only batches
 * that the reservation would accept (same eligibility as {@link Allocator}: available &gt; 0, shelf life beyond the
 * offer's {@code minShelfDays}). Read-only, no locks: the reservation re-checks and falls back to ADR-012.
 */
@Service
public class SourcingService {

    private final OfferRepository offers;
    private final BatchRepository batches;
    private final WarehouseRepository warehouses;
    private final Clock clock;

    public SourcingService(OfferRepository offers, BatchRepository batches, WarehouseRepository warehouses,
                           Clock clock) {
        this.offers = offers;
        this.batches = batches;
        this.warehouses = warehouses;
        this.clock = clock;
    }

    public record LineInput(String offerId, Integer qty) {
    }

    public record GeoInput(Double lat, Double lon) {
    }

    public record QuoteRequest(List<LineInput> lines, GeoInput dropOff) {
    }

    public record WarehouseRef(String warehouseId, String code, String name, String address, Double distanceKm) {
    }

    public record AllocationView(String warehouseId, String offerId, int qty) {
    }

    public record SourcingOption(int rank, boolean singleWarehouse, List<WarehouseRef> warehouses,
                                 List<AllocationView> allocation) {
    }

    public record Shortage(String offerId, int requested, int available) {
    }

    public record SellerSourcing(String sellerCompanyId, List<SourcingOption> sourcingOptions,
                                 List<Shortage> shortages) {
    }

    public record QuoteResponse(List<SellerSourcing> sellers) {
    }

    @Transactional(readOnly = true)
    public QuoteResponse quote(QuoteRequest req) {
        Map<UUID, Integer> qtyByOffer = new LinkedHashMap<>();
        for (LineInput l : req.lines() == null ? List.<LineInput>of() : req.lines()) {
            UUID id = parse(l.offerId());
            if (id != null && l.qty() != null && l.qty() > 0) qtyByOffer.merge(id, l.qty(), Integer::sum);
        }
        Map<UUID, Offer> offerMap = offers.findAllById(qtyByOffer.keySet()).stream()
                .filter(o -> o.getStatus() == OfferStatus.ACTIVE)
                .collect(Collectors.toMap(Offer::getId, Function.identity()));
        Map<UUID, List<Offer>> bySeller = offerMap.values().stream()
                .sorted(Comparator.comparing(o -> new ArrayList<>(qtyByOffer.keySet()).indexOf(o.getId())))
                .collect(Collectors.groupingBy(Offer::getSellerCompanyId, LinkedHashMap::new, Collectors.toList()));
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        List<SellerSourcing> out = new ArrayList<>();
        for (Map.Entry<UUID, List<Offer>> e : bySeller.entrySet()) {
            out.add(forSeller(e.getKey(), e.getValue(), qtyByOffer, req.dropOff(), today));
        }
        return new QuoteResponse(out);
    }

    private SellerSourcing forSeller(UUID seller, List<Offer> sellerOffers, Map<UUID, Integer> qtyByOffer,
                                     GeoInput dropOff, LocalDate today) {
        List<Warehouse> whs = new ArrayList<>(warehouses.findByOwnerCompanyIdAndActiveTrue(seller));
        Map<UUID, Double> distance = new HashMap<>();
        for (Warehouse w : whs) {
            distance.put(w.getId(), distanceKm(w, dropOff));
        }
        whs.sort(Comparator.comparing((Warehouse w) -> distance.get(w.getId()) == null ? Double.MAX_VALUE
                : distance.get(w.getId())).thenComparing(Warehouse::getCode));
        Map<UUID, Warehouse> whById = whs.stream().collect(Collectors.toMap(Warehouse::getId, Function.identity()));

        Map<UUID, Offer> byId = sellerOffers.stream().collect(Collectors.toMap(Offer::getId, Function.identity()));
        Map<UUID, Map<UUID, Integer>> available = new HashMap<>();
        for (Batch b : batches.findByOfferIdIn(byId.keySet())) {
            Offer o = byId.get(b.getOfferId());
            if (o == null || !whById.containsKey(b.getWarehouseId()) || b.available() <= 0) {
                continue;
            }
            if (b.getExpiresAt() != null && !b.getExpiresAt().isAfter(today.plusDays(o.getMinShelfDays()))) {
                continue;
            }
            available.computeIfAbsent(o.getId(), k -> new HashMap<>()).merge(b.getWarehouseId(), b.available(),
                    Integer::sum);
        }
        List<SourcingPlanner.Demand> demands = sellerOffers.stream()
                .map(o -> new SourcingPlanner.Demand(o.getId(), qtyByOffer.get(o.getId()))).toList();
        List<SourcingPlanner.Option> options = SourcingPlanner.plan(demands, available,
                whs.stream().map(Warehouse::getId).toList());

        List<SourcingOption> views = new ArrayList<>();
        int rank = 1;
        for (SourcingPlanner.Option opt : options) {
            List<WarehouseRef> refs = opt.warehouses().stream().map(id -> {
                Warehouse w = whById.get(id);
                return new WarehouseRef(id.toString(), w.getCode(), w.getName(), w.getAddress(), distance.get(id));
            }).toList();
            List<AllocationView> alloc = opt.allocation().stream()
                    .map(a -> new AllocationView(a.warehouseId().toString(), a.offerId().toString(), a.qty())).toList();
            views.add(new SourcingOption(rank++, opt.singleWarehouse(), refs, alloc));
        }
        List<Shortage> shortages = new ArrayList<>();
        for (SourcingPlanner.Demand d : demands) {
            int total = available.getOrDefault(d.offerId(), Map.of()).values().stream().mapToInt(Integer::intValue).sum();
            if (total < d.qty()) shortages.add(new Shortage(d.offerId().toString(), d.qty(), total));
        }
        return new SellerSourcing(seller.toString(), views, shortages);
    }

    private static Double distanceKm(Warehouse w, GeoInput dropOff) {
        if (dropOff == null || dropOff.lat() == null || dropOff.lon() == null || w.getLat() == null
                || w.getLng() == null) {
            return null;
        }
        double km = Allocator.haversineKm(dropOff.lat(), dropOff.lon(), w.getLat().doubleValue(),
                w.getLng().doubleValue());
        return BigDecimal.valueOf(km).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private static UUID parse(String id) {
        try {
            return id == null ? null : UUID.fromString(id.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

}
