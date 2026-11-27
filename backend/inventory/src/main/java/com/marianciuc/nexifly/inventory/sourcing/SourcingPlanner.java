package com.marianciuc.nexifly.inventory.sourcing;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sourcing options of one seller (vault 39 §2.1, ADR-033): every subset of the seller's warehouses that covers all
 * lines by {@code available} (full enumeration, 2^n with n ≤ {@link #MAX_WAREHOUSES}), only minimal subsets (a superset
 * of a covering subset only adds a shipment), with a line split per warehouse. Options are ordered: a single
 * warehouse first (ADR-012), then fewer warehouses, then nearer to the drop-off (warehouse order). At most
 * {@link #MAX_OPTIONS} options. The cost ranking (logistic quotes, {@code ETA ≤ requiredBy}) is done by orders. Pure.
 */
public final class SourcingPlanner {

    public static final int MAX_OPTIONS = 3;
    /** Guard for the 2^n enumeration (a seller has 1–5 warehouses; 2^10 = 1024 is still cheap). */
    public static final int MAX_WAREHOUSES = 10;

    /** One order line: offer and quantity. */
    public record Demand(UUID offerId, int qty) {
    }

    /** Allocation of {@code qty} of an offer to a warehouse. */
    public record Allocation(UUID warehouseId, UUID offerId, int qty) {
    }

    /** One option: the warehouses used (in warehouse order) and the line split. */
    public record Option(List<UUID> warehouses, List<Allocation> allocation) {
        public boolean singleWarehouse() {
            return warehouses.size() == 1;
        }
    }

    /**
     * @param demands        order lines of one seller (duplicates of an offer are summed)
     * @param available      offerId → warehouseId → available quantity (eligible batches only)
     * @param warehouseOrder the seller's active warehouses, preferred first (nearest to the drop-off)
     * @return up to {@link #MAX_OPTIONS} options; empty when no subset covers all lines
     */
    public static List<Option> plan(List<Demand> demands, Map<UUID, Map<UUID, Integer>> available,
                                    List<UUID> warehouseOrder) {
        Map<UUID, Integer> need = new LinkedHashMap<>();
        for (Demand d : demands) {
            if (d.qty() > 0) need.merge(d.offerId(), d.qty(), Integer::sum);
        }
        if (need.isEmpty() || warehouseOrder.isEmpty()) return List.of();
        List<UUID> whs = warehouseOrder.size() > MAX_WAREHOUSES ? warehouseOrder.subList(0, MAX_WAREHOUSES)
                : warehouseOrder;
        int n = whs.size();
        List<Integer> covering = new ArrayList<>();
        for (int mask = 1; mask < (1 << n); mask++) {
            if (covers(mask, whs, need, available)) covering.add(mask);
        }
        List<Integer> minimal = covering.stream()
                .filter(m -> covering.stream().noneMatch(o -> o != m && (o & m) == o))
                .sorted(Comparator.comparingInt(Integer::bitCount).thenComparing(m -> rankKey(m, n)))
                .limit(MAX_OPTIONS)
                .toList();
        List<Option> out = new ArrayList<>();
        for (int mask : minimal) {
            List<UUID> used = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                if ((mask & (1 << i)) != 0) used.add(whs.get(i));
            }
            out.add(new Option(List.copyOf(used), split(used, need, available)));
        }
        return out;
    }

    /** Lexicographic key of the warehouse positions in a subset (lower position = preferred warehouse). */
    private static String rankKey(int mask, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if ((mask & (1 << i)) != 0) sb.append((char) ('A' + i));
        }
        return sb.toString();
    }

    private static boolean covers(int mask, List<UUID> whs, Map<UUID, Integer> need,
                                  Map<UUID, Map<UUID, Integer>> available) {
        for (Map.Entry<UUID, Integer> e : need.entrySet()) {
            int sum = 0;
            Map<UUID, Integer> perWh = available.getOrDefault(e.getKey(), Map.of());
            for (int i = 0; i < whs.size(); i++) {
                if ((mask & (1 << i)) != 0) sum += Math.max(0, perWh.getOrDefault(whs.get(i), 0));
            }
            if (sum < e.getValue()) return false;
        }
        return true;
    }

    /**
     * Line split inside a subset: a line that one warehouse of the subset covers is taken whole from the first such
     * warehouse (fewest picks); otherwise greedily from the warehouses with the most stock.
     */
    static List<Allocation> split(List<UUID> used, Map<UUID, Integer> need, Map<UUID, Map<UUID, Integer>> available) {
        List<Allocation> out = new ArrayList<>();
        for (Map.Entry<UUID, Integer> e : need.entrySet()) {
            UUID offer = e.getKey();
            int qty = e.getValue();
            Map<UUID, Integer> perWh = available.getOrDefault(offer, Map.of());
            UUID whole = used.stream().filter(w -> perWh.getOrDefault(w, 0) >= qty).findFirst().orElse(null);
            if (whole != null) {
                out.add(new Allocation(whole, offer, qty));
                continue;
            }
            List<UUID> byStock = new ArrayList<>(used);
            byStock.sort(Comparator.comparingInt((UUID w) -> -perWh.getOrDefault(w, 0)).thenComparingInt(used::indexOf));
            int remaining = qty;
            for (UUID w : byStock) {
                if (remaining == 0) break;
                int take = Math.min(remaining, Math.max(0, perWh.getOrDefault(w, 0)));
                if (take > 0) {
                    out.add(new Allocation(w, offer, take));
                    remaining -= take;
                }
            }
        }
        return out;
    }

    private SourcingPlanner() {
    }
}
