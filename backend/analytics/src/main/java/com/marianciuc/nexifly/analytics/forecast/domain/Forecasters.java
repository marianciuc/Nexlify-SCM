package com.marianciuc.nexifly.analytics.forecast.domain;

import java.util.Arrays;
import java.util.Optional;

/** Fits a method on a history; everything (α, initialisation, indices) comes from that history only. */
public final class Forecasters {

    private Forecasters() {
    }

    public static Fitted fit(ForecastMethod m, WeeklySeries history) {
        double[] y = history.values();
        return switch (m) {
            case MA4 -> new Fitted(m, null, Arrays.stream(y, Math.max(0, y.length - 4), y.length).average().orElse(0),
                    null);
            case SES -> {
                double alpha = Ses.bestAlpha(y);
                yield new Fitted(m, alpha, Ses.lastLevel(y, alpha), null);
            }
            case SBA -> new Fitted(m, CrostonSba.ALPHA, CrostonSba.forecast(y, CrostonSba.ALPHA), null);
            case SES_SEASONAL -> seasonal(history);
        };
    }

    /**
     * Indices from this history; SES on the deseasonalised series (weeks of months with an index below
     * {@link SeasonalIndices#MIN_INDEX} skipped). A history too short for indices (a backtest origin of a 104–116-week
     * series) is fitted as plain SES, flat.
     */
    private static Fitted seasonal(WeeklySeries history) {
        Optional<double[]> indices = SeasonalIndices.estimate(history);
        if (indices.isEmpty()) {
            double alpha = Ses.bestAlpha(history.values());
            return new Fitted(ForecastMethod.SES_SEASONAL, alpha, Ses.lastLevel(history.values(), alpha), null);
        }
        double[] idx = indices.get();
        double[] deseasonalised = new double[history.length()];
        int k = 0;
        for (int t = 0; t < history.length(); t++) {
            double index = idx[ForecastWeeks.monthOf(history.weekAt(t)) - 1];
            if (index >= SeasonalIndices.MIN_INDEX) {
                deseasonalised[k++] = history.values()[t] / index;
            }
        }
        double[] d = Arrays.copyOf(deseasonalised, k);
        double alpha = Ses.bestAlpha(d);
        return new Fitted(ForecastMethod.SES_SEASONAL, alpha, Ses.lastLevel(d, alpha), idx);
    }
}
