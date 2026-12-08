package com.marianciuc.nexifly.analytics.forecast.domain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Rolling-origin one-step backtest (spec §5.7, Tashman 2000): for each of the last k = min(13, n − 8) weeks t the method
 * is fitted on weeks before t only and forecasts week t.
 */
public final class Backtest {

    public static final String TOO_FEW_WEEKS = "TOO_FEW_WEEKS";
    public static final int MAX_WINDOW = 13;
    public static final int MIN_WINDOW = 4;

    private Backtest() {
    }

    public static int window(int n) {
        return Math.min(MAX_WINDOW, n - 8);
    }

    public static BacktestResult run(ForecastMethod m, WeeklySeries s) {
        int n = s.length();
        int k = window(n);
        if (k < MIN_WINDOW) {
            return new BacktestResult(m, null, List.of(), null, null, null, null, TOO_FEW_WEEKS);
        }
        List<BacktestPoint> points = new ArrayList<>(k);
        Double alpha = null;
        for (int t = n - k; t < n; t++) {
            Fitted f = Forecasters.fit(m, s.prefix(t));
            alpha = f.alpha();
            points.add(new BacktestPoint(s.weekAt(t), s.values()[t], f.valueFor(s.weekAt(t))));
        }
        return evaluate(m, alpha, points, Arrays.copyOf(s.values(), n - k));
    }

    static BacktestResult evaluate(ForecastMethod m, Double alpha, List<BacktestPoint> points, double[] before) {
        Double wape = ForecastMetrics.wape(points);
        Double mase = ForecastMetrics.mase(points, before);
        String reason = wape == null ? ForecastMetrics.NO_DEMAND_IN_BACKTEST
                : mase == null ? ForecastMetrics.MASE_UNDEFINED : null;
        return new BacktestResult(m, alpha, points, wape, ForecastMetrics.bias(points), mase,
                ForecastMetrics.sigmaE(points), reason);
    }
}
