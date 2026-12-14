package com.marianciuc.nexifly.orders.sourcing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Choice of the sourcing option inside one seller (vault 39 §2.1 step 3, ADR-033, T-SRC-01/02, T-ORD-14):
 * <ol>
 *   <li>filter {@code ETA ≤ requiredBy} (ETA of an option = latest leg; no {@code requiredBy} = no filter);</li>
 *   <li>objective {@code min Σ C_solo} over the option's shipments (one logistic quote per warehouse);</li>
 *   <li>tie within ±3 % of the cheapest → fewer warehouses (one pickup), then cheaper, then inventory rank.</li>
 * </ol>
 * No on-time option → {@link DateUnreachable} with the nearest reachable date (422 DELIVERY_DATE_UNREACHABLE). Pure.
 */
public final class SourcingRanker {

    /** Accepted design parameter of note 39 §2.1: costs within 3 % are a tie. */
    public static final BigDecimal TIE_TOLERANCE = new BigDecimal("0.03");

    /** One shipment of an option: pickup warehouse, logistic quote ({@code C_solo}, price) and delivery date. */
    public record Leg(String warehouseId, String warehouseCode, BigDecimal soloCostNet, BigDecimal priceNet,
                      LocalDate eta, String vehicle, boolean fallback) {
    }

    /** A candidate priced by logistic, one leg per warehouse. */
    public record Evaluated(SourcingCatalog.Candidate candidate, List<Leg> legs) {
        public BigDecimal soloCost() {
            return legs.stream().map(Leg::soloCostNet).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        public BigDecimal price() {
            return legs.stream().map(Leg::priceNet).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        public LocalDate eta() {
            return legs.stream().map(Leg::eta).max(Comparator.naturalOrder()).orElseThrow();
        }

        public int warehouses() {
            return legs.size();
        }

        boolean onTime(LocalDate requiredBy) {
            return requiredBy == null || !eta().isAfter(requiredBy);
        }
    }

    /** @param ordered chosen first, then the other on-time options, then the late ones (each by cost) */
    public record Ranking(Evaluated chosen, List<Evaluated> ordered, LocalDate requiredBy) {
        public boolean onTime(Evaluated e) {
            return e.onTime(requiredBy);
        }
    }

    public static class DateUnreachable extends RuntimeException {
        private final transient LocalDate nearest;

        public DateUnreachable(LocalDate nearest, LocalDate requiredBy) {
            super("Delivery by " + requiredBy + " is not reachable; nearest date " + nearest);
            this.nearest = nearest;
        }

        public LocalDate nearest() {
            return nearest;
        }
    }

    private static final Comparator<Evaluated> BY_COST = Comparator.comparing(Evaluated::soloCost)
            .thenComparingInt(Evaluated::warehouses).thenComparingInt(e -> e.candidate().rank());

    public static Ranking rank(List<Evaluated> options, LocalDate requiredBy) {
        if (options.isEmpty()) throw new IllegalArgumentException("no sourcing options");
        List<Evaluated> onTime = options.stream().filter(e -> e.onTime(requiredBy)).sorted(BY_COST).toList();
        if (onTime.isEmpty()) {
            LocalDate nearest = options.stream().map(Evaluated::eta).min(Comparator.naturalOrder()).orElseThrow();
            throw new DateUnreachable(nearest, requiredBy);
        }
        BigDecimal limit = onTime.getFirst().soloCost().multiply(BigDecimal.ONE.add(TIE_TOLERANCE));
        Evaluated chosen = onTime.stream().filter(e -> e.soloCost().compareTo(limit) <= 0)
                .min(Comparator.comparingInt(Evaluated::warehouses).thenComparing(BY_COST)).orElseThrow();
        List<Evaluated> ordered = new ArrayList<>();
        ordered.add(chosen);
        onTime.stream().filter(e -> e != chosen).forEach(ordered::add);
        options.stream().filter(e -> !e.onTime(requiredBy)).sorted(BY_COST).forEach(ordered::add);
        return new Ranking(chosen, List.copyOf(ordered), requiredBy);
    }

    private SourcingRanker() {
    }
}
