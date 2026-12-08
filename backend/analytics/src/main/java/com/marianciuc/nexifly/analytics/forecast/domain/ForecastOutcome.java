package com.marianciuc.nexifly.analytics.forecast.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Result for one product. {@code state} NO_HISTORY | NO_DEMAND | FORECAST; {@code seasonality} STRONG | WEAK | NONE;
 * {@code seasonalityReason} SHORT_HISTORY (fewer than 104 weeks) or null. For NO_HISTORY/NO_DEMAND classification,
 * selection and indices are null and the path is empty.
 */
public record ForecastOutcome(String state, Classification classification, Selection selection,
        List<ForecastPoint> path, double[] seasonalIndices, String seasonality, String seasonalityReason) {

    public static final String NO_HISTORY = "NO_HISTORY";
    public static final String NO_DEMAND = "NO_DEMAND";
    public static final String FORECAST = "FORECAST";
    public static final String SHORT_HISTORY = "SHORT_HISTORY";

    public ForecastOutcome {
        path = List.copyOf(path);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ForecastOutcome f && state.equals(f.state)
                && Objects.equals(classification, f.classification) && Objects.equals(selection, f.selection)
                && path.equals(f.path) && Arrays.equals(seasonalIndices, f.seasonalIndices)
                && seasonality.equals(f.seasonality) && Objects.equals(seasonalityReason, f.seasonalityReason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(state, classification, selection, path, Arrays.hashCode(seasonalIndices), seasonality,
                seasonalityReason);
    }

    @Override
    public String toString() {
        return "ForecastOutcome[state=" + state + ", classification=" + classification + ", selection=" + selection
                + ", path=" + path + ", seasonalIndices=" + Arrays.toString(seasonalIndices) + ", seasonality="
                + seasonality + ", seasonalityReason=" + seasonalityReason + "]";
    }
}
