package com.marianciuc.nexifly.inventory.transfer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import java.util.function.IntFunction;

/**
 * Rebalancing signal, quantity and benefit (vault 39 §4.1–§4.4). Pure function, unit-tested with the §4.4 example
 * (glue POZ1 ← SZC1: qty 200, B = 372,00).
 */
public final class RebalanceMath {

    private RebalanceMath() {
    }

    /** Daily demand {@code d}, availability and in-transit of one (offer, warehouse). */
    public record Side(int available, double dailyDemand, int onHand) {
        public double cover() {
            return dailyDemand <= 0 ? Double.POSITIVE_INFINITY : available / dailyDemand;
        }
    }

    public record Thresholds(int minCoverDays, int maxCoverDays, int targetCoverDays) {
    }

    /** Packing: units per pallet and per carton (rounding down to the pallet, or the carton below one pallet). */
    public record Packing(int unitsPerPallet, int unitsPerCarton) {
    }

    public record Result(int quantity, double coverFrom, double coverTo, double coverAfter, BigDecimal benefit,
                         BigDecimal price) {
    }

    /**
     * @param inTransitIn     units already travelling to the recipient
     * @param leadTimeDays    supplier replenishment lead time L
     * @param marginUnit      price − average cost per unit
     * @param priceForQty     transfer price for a quantity (backhaul quote or estimate)
     * @return a proposal when the signal fires and the benefit exceeds the transfer price
     */
    public static Optional<Result> evaluate(Side donor, Side recipient, int inTransitIn, Thresholds t, Packing packing,
                                            int leadTimeDays, BigDecimal marginUnit,
                                            IntFunction<BigDecimal> priceForQty) {
        if (recipient.dailyDemand() <= 0 || donor.available() <= 0) {
            return Optional.empty();
        }
        double coverTo = recipient.cover();
        double coverFrom = donor.cover();
        if (!(coverTo < t.minCoverDays()) || !(coverFrom > t.maxCoverDays())) {
            return Optional.empty();
        }
        double need = t.targetCoverDays() * recipient.dailyDemand() - recipient.available() - inTransitIn;
        double surplus = donor.available() - t.targetCoverDays() * Math.max(0, donor.dailyDemand());
        int qty = floorToPack((int) Math.floor(Math.min(need, surplus)), packing);
        if (qty <= 0) {
            return Optional.empty();
        }
        BigDecimal benefit = BigDecimal.valueOf(Math.max(0, leadTimeDays - coverTo))
                .multiply(BigDecimal.valueOf(recipient.dailyDemand()))
                .multiply(marginUnit)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal price = priceForQty.apply(qty);
        if (benefit.compareTo(price) <= 0) {
            return Optional.empty();
        }
        double coverAfter = (recipient.available() + inTransitIn + qty) / recipient.dailyDemand();
        return Optional.of(new Result(qty, round1(coverFrom), round1(coverTo), round1(coverAfter), benefit, price));
    }

    static int floorToPack(int qty, Packing packing) {
        if (qty <= 0) {
            return 0;
        }
        int pallet = Math.max(1, packing.unitsPerPallet());
        if (qty >= pallet) {
            return qty / pallet * pallet;
        }
        int carton = Math.max(1, packing.unitsPerCarton());
        return qty / carton * carton;
    }

    static double round1(double value) {
        if (Double.isInfinite(value)) {
            return 999.0;
        }
        return Math.round(value * 10) / 10.0;
    }
}
