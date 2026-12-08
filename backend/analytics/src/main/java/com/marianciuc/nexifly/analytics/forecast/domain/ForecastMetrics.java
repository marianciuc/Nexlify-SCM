package com.marianciuc.nexifly.analytics.forecast.domain;

import java.util.List;

/** Backtest metrics (spec §5.7); undefined → null, never NaN or Infinity. */
public final class ForecastMetrics {

    public static final String NO_DEMAND_IN_BACKTEST = "NO_DEMAND_IN_BACKTEST";
    /** MASE has no naive baseline: fewer than 2 weeks before the window, or none of them differs from the previous. */
    public static final String MASE_NO_BASELINE = "MASE_NO_BASELINE";

    private ForecastMetrics() {
    }

    /** Σ|A − F| / ΣA; null when ΣA = 0. */
    public static Double wape(List<BacktestPoint> points) {
        double actual = sumActual(points);
        if (actual <= 0) {
            return null;
        }
        return points.stream().mapToDouble(p -> Math.abs(p.actual() - p.forecast())).sum() / actual;
    }

    /** Σ(F − A) / ΣA; null when ΣA = 0. */
    public static Double bias(List<BacktestPoint> points) {
        double actual = sumActual(points);
        if (actual <= 0) {
            return null;
        }
        return points.stream().mapToDouble(p -> p.forecast() - p.actual()).sum() / actual;
    }

    /** mean|A − F| / mean|yₜ − yₜ₋₁| over {@code before}; null with fewer than 2 weeks before or a 0 denominator. */
    public static Double mase(List<BacktestPoint> points, double[] before) {
        if (points.isEmpty() || before.length < 2) {
            return null;
        }
        double naive = 0;
        for (int t = 1; t < before.length; t++) {
            naive += Math.abs(before[t] - before[t - 1]);
        }
        naive /= before.length - 1;
        if (naive <= 0) {
            return null;
        }
        return points.stream().mapToDouble(p -> Math.abs(p.actual() - p.forecast())).average().orElseThrow() / naive;
    }

    /** √(mean (A − F)²); null without points. */
    public static Double sigmaE(List<BacktestPoint> points) {
        if (points.isEmpty()) {
            return null;
        }
        return Math.sqrt(points.stream().mapToDouble(p -> (p.actual() - p.forecast()) * (p.actual() - p.forecast()))
                .average().orElseThrow());
    }

    private static double sumActual(List<BacktestPoint> points) {
        return points.stream().mapToDouble(BacktestPoint::actual).sum();
    }
}
