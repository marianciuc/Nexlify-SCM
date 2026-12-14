package com.marianciuc.nexifly.analytics.forecast.domain;

import java.util.Optional;

/** Spec §5.13: K = purchased / sold over 26 weeks, read together with the stock cover and the status now. */
public final class PurchaseVerdicts {

    public static final double TOO_MUCH_K = 1.25;
    public static final double TOO_LITTLE_K = 0.8;

    private PurchaseVerdicts() {
    }

    /** K rounded to 4 decimals; null when nothing was sold. */
    public static Double ratio(int purchased26, int sold26) {
        return sold26 > 0 ? Round.r4((double) purchased26 / sold26) : null;
    }

    /** Empty when both are 0. {@code coverWeeks} null (no demand) counts as above any need. */
    public static Optional<PurchaseVerdict> of(int purchased26, int sold26, Double coverWeeks, double neededWeeks,
            ReplenishmentStatus status, boolean hadZeroAvailableDay) {
        if (sold26 <= 0) {
            return purchased26 > 0 ? Optional.of(PurchaseVerdict.TOO_MUCH) : Optional.empty();
        }
        double k = (double) purchased26 / sold26;
        if (k > TOO_MUCH_K && (coverWeeks == null || coverWeeks > neededWeeks)) {
            return Optional.of(PurchaseVerdict.TOO_MUCH);
        }
        if (k < TOO_LITTLE_K && (status == ReplenishmentStatus.ORDER_NOW || hadZeroAvailableDay)) {
            return Optional.of(PurchaseVerdict.TOO_LITTLE);
        }
        return Optional.of(PurchaseVerdict.BALANCED);
    }
}
