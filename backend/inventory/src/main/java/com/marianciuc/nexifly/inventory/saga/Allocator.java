package com.marianciuc.nexifly.inventory.saga;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.stock.Batch;

/**
 * Pure allocation of order lines onto locked batches (vault 09 §4, ADR-010): first a single warehouse that covers
 * the whole order (nearest to the drop-off first), otherwise a greedy split; inside a warehouse batches are taken by
 * the offer's policy (FEFO: expiry asc, nulls last, then receipt; FIFO: receipt; LIFO: receipt desc). Batches that
 * expire within {@code minShelfDays} are not eligible. Mutates nothing.
 */
public final class Allocator {

    public record Demand(UUID offerId, int qty, String policy, int minShelfDays) {
    }

    public record Pick(Batch batch, UUID offerId, int qty) {
    }

    /** picks on success; {@code missing} = offerId → available when the order cannot be covered. */
    public record Result(List<Pick> picks, Map<UUID, Integer> missing) {
        public boolean ok() {
            return missing.isEmpty();
        }
    }

    private Allocator() {
    }

    public static Result allocate(List<Demand> demands, List<Batch> lockedBatches, List<UUID> warehouseOrder,
                                  LocalDate today) {
        Map<UUID, Map<UUID, List<Batch>>> byOfferWh = new HashMap<>();
        Map<UUID, Demand> demandByOffer = new LinkedHashMap<>();
        for (Demand d : demands) {
            demandByOffer.merge(d.offerId(), d, (a, b) -> new Demand(a.offerId(), a.qty() + b.qty(), a.policy(), a.minShelfDays()));
        }
        for (Batch b : lockedBatches) {
            Demand d = demandByOffer.get(b.getOfferId());
            if (d == null || !warehouseOrder.contains(b.getWarehouseId()) || b.available() <= 0) {
                continue;
            }
            if (b.getExpiresAt() != null && !b.getExpiresAt().isAfter(today.plusDays(d.minShelfDays()))) {
                continue;
            }
            byOfferWh.computeIfAbsent(b.getOfferId(), k -> new HashMap<>())
                    .computeIfAbsent(b.getWarehouseId(), k -> new ArrayList<>()).add(b);
        }
        byOfferWh.forEach((offerId, perWh) -> perWh.values()
                .forEach(list -> list.sort(policy(demandByOffer.get(offerId).policy()))));

        // 1) one warehouse for the whole order
        for (UUID wh : warehouseOrder) {
            boolean covers = demandByOffer.values().stream().allMatch(d -> availableIn(byOfferWh, d.offerId(), wh) >= d.qty());
            if (covers) {
                List<Pick> picks = new ArrayList<>();
                for (Demand d : demandByOffer.values()) {
                    take(byOfferWh.get(d.offerId()).get(wh), d.offerId(), d.qty(), picks);
                }
                return new Result(picks, Map.of());
            }
        }
        // 2) greedy split: per line, warehouses with the largest coverage first (ties: warehouse order)
        Map<UUID, Integer> missing = new LinkedHashMap<>();
        List<Pick> picks = new ArrayList<>();
        for (Demand d : demandByOffer.values()) {
            Map<UUID, List<Batch>> perWh = byOfferWh.getOrDefault(d.offerId(), Map.of());
            int total = perWh.values().stream().flatMap(List::stream).mapToInt(Batch::available).sum();
            if (total < d.qty()) {
                missing.put(d.offerId(), total);
                continue;
            }
            List<UUID> order = new ArrayList<>(warehouseOrder);
            order.sort(Comparator.comparingInt((UUID w) -> -availableIn(byOfferWh, d.offerId(), w))
                    .thenComparingInt(warehouseOrder::indexOf));
            int remaining = d.qty();
            for (UUID wh : order) {
                if (remaining == 0) {
                    break;
                }
                List<Batch> list = perWh.get(wh);
                if (list != null) {
                    remaining = take(list, d.offerId(), remaining, picks);
                }
            }
        }
        return missing.isEmpty() ? new Result(picks, Map.of()) : new Result(List.of(), missing);
    }

    private static int availableIn(Map<UUID, Map<UUID, List<Batch>>> idx, UUID offerId, UUID wh) {
        return idx.getOrDefault(offerId, Map.of()).getOrDefault(wh, List.of()).stream().mapToInt(Batch::available).sum();
    }

    private static int take(List<Batch> batches, UUID offerId, int qty, List<Pick> picks) {
        int remaining = qty;
        for (Batch b : batches) {
            if (remaining == 0) {
                break;
            }
            int q = Math.min(remaining, b.available());
            if (q > 0) {
                picks.add(new Pick(b, offerId, q));
                remaining -= q;
            }
        }
        return remaining;
    }

    static Comparator<Batch> policy(String policy) {
        Comparator<Batch> byReceipt = Comparator.comparing(Batch::getReceivedAt);
        return switch (policy == null ? "FEFO" : policy) {
            case "FIFO" -> byReceipt.thenComparing(Batch::getId);
            case "LIFO" -> byReceipt.reversed().thenComparing(Batch::getId);
            default -> Comparator.comparing(Batch::getExpiresAt, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(byReceipt).thenComparing(Batch::getId);
        };
    }

    /** Great-circle distance in km (warehouse ordering by drop-off). */
    public static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
