package com.marianciuc.nexifly.analytics.forecast.domain;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Objects;

/**
 * A method fitted on some history: flat {@code level}, or for {@code SES_SEASONAL} with indices {@code level × I[month]}
 * (0 for months whose index is below {@link SeasonalIndices#MIN_INDEX}). {@code seasonal} null → flat.
 */
public record Fitted(ForecastMethod method, Double alpha, double level, double[] seasonal) {

    public double valueFor(LocalDate week) {
        if (method != ForecastMethod.SES_SEASONAL || seasonal == null) {
            return level;
        }
        double index = seasonal[ForecastWeeks.monthOf(week) - 1];
        return index < SeasonalIndices.MIN_INDEX ? 0 : level * index;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Fitted f && method == f.method && Objects.equals(alpha, f.alpha)
                && Double.compare(level, f.level) == 0 && Arrays.equals(seasonal, f.seasonal);
    }

    @Override
    public int hashCode() {
        return Objects.hash(method, alpha, level, Arrays.hashCode(seasonal));
    }

    @Override
    public String toString() {
        return "Fitted[method=" + method + ", alpha=" + alpha + ", level=" + level + ", seasonal="
                + Arrays.toString(seasonal) + "]";
    }
}
