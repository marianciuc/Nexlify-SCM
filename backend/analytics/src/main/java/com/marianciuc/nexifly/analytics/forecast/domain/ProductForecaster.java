package com.marianciuc.nexifly.analytics.forecast.domain;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/** One product end to end: special states, classification, method choice, 12-week path, seasonality label. */
public final class ProductForecaster {

    /** Fewer complete weeks since the first sale → NO_HISTORY. */
    public static final int MIN_WEEKS = 8;
    /** No sale in this many last weeks → NO_DEMAND. */
    public static final int QUIET_WEEKS = 26;

    private ProductForecaster() {
    }

    /**
     * {@code s} runs from the first sale week to {@code asOfWeek} (the last complete week), as built by
     * {@link WeeklySeries#build}; a product never sold (empty series) is NO_HISTORY.
     */
    public static ForecastOutcome forecast(WeeklySeries s, LocalDate asOfWeek) {
        int n = s.length();
        if (n < MIN_WEEKS) {
            return special(ForecastOutcome.NO_HISTORY);
        }
        if (Arrays.stream(s.values(), Math.max(0, n - QUIET_WEEKS), n).noneMatch(v -> v > 0)) {
            return special(ForecastOutcome.NO_DEMAND);
        }
        Classification c = DemandClassifier.classify(s.values());
        Selection selection = MethodSelector.select(s, c);
        List<ForecastPoint> path = ForecastPath.of(selection.fitted(), asOfWeek.plusWeeks(1),
                selection.chosen().sigmaE(), ForecastPath.HORIZON);
        double[] indices = SeasonalIndices.estimate(s).orElse(null);
        return new ForecastOutcome(ForecastOutcome.FORECAST, c, selection, path, indices,
                SeasonalIndices.label(selection.method(), selection.fitted().seasonal()),
                n < SeasonalIndices.MIN_WEEKS ? ForecastOutcome.SHORT_HISTORY : null);
    }

    private static ForecastOutcome special(String state) {
        return new ForecastOutcome(state, null, null, List.of(), null, "NONE", null);
    }
}
