package com.marianciuc.nexifly.analytics.forecast.domain;

import java.util.Arrays;
import java.util.Optional;

/**
 * Monthly multiplicative indices (spec §5.6, §14.3) over the last ⌊n/52⌋·52 weeks: Iₘ = mean of the weeks of month m /
 * mean of the twelve monthly means, so the twelve average to 1. Index 0 = January; a week's month is its Thursday's.
 */
public final class SeasonalIndices {

    public static final int MIN_WEEKS = 104;
    /** Months below this index are skipped when deseasonalising and forecast 0 ("poza sezonem"). */
    public static final double MIN_INDEX = 0.05;
    /** max/min at or above this → "STRONG". */
    public static final double STRONG_RATIO = 1.5;

    private SeasonalIndices() {
    }

    /** Empty below {@link #MIN_WEEKS} weeks or when the years used carry no demand. */
    public static Optional<double[]> estimate(WeeklySeries s) {
        int n = s.length();
        if (n < MIN_WEEKS) {
            return Optional.empty();
        }
        int from = n - (n / 52) * 52;
        double[] sum = new double[12];
        int[] count = new int[12];
        for (int t = from; t < n; t++) {
            int m = ForecastWeeks.monthOf(s.weekAt(t)) - 1;
            sum[m] += s.values()[t];
            count[m]++;
        }
        // 52 consecutive weeks hold at least four Thursdays of every month, so no count is 0
        double[] means = new double[12];
        for (int m = 0; m < 12; m++) {
            means[m] = sum[m] / count[m];
        }
        double overall = Arrays.stream(means).average().orElseThrow();
        if (overall <= 0) {
            return Optional.empty();
        }
        return Optional.of(Arrays.stream(means).map(v -> v / overall).toArray());
    }

    /** max/min of the indices; a minimum below {@link #MIN_INDEX} counts as {@link #MIN_INDEX} (always finite). */
    public static double strength(double[] idx) {
        double max = Arrays.stream(idx).max().orElseThrow();
        double min = Arrays.stream(idx).min().orElseThrow();
        return max / Math.max(min, MIN_INDEX);
    }

    /** "STRONG" / "WEAK" when the seasonal method won the backtest, "NONE" otherwise (spec §5.6). */
    public static String label(ForecastMethod chosen, double[] idx) {
        if (chosen != ForecastMethod.SES_SEASONAL || idx == null) {
            return "NONE";
        }
        return strength(idx) >= STRONG_RATIO ? "STRONG" : "WEAK";
    }
}
