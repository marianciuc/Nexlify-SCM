package com.marianciuc.nexifly.analytics.forecast.domain;

import java.util.List;

/**
 * Backtest of one method. Undefined metrics are null; {@code reason} names the first undefined one ({@code
 * TOO_FEW_WEEKS}, {@code NO_DEMAND_IN_BACKTEST} for WAPE/bias, {@code MASE_UNDEFINED}), null when all are defined.
 * {@code alpha} is the α fitted at the last origin (SBA 0.1, MA4 null). Values are raw; callers round on output.
 */
public record BacktestResult(ForecastMethod method, Double alpha, List<BacktestPoint> points, Double wape, Double bias,
        Double mase, Double sigmaE, String reason) {

    public BacktestResult {
        points = List.copyOf(points);
    }
}
