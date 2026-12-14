package com.marianciuc.nexifly.analytics.forecast.domain;

import java.util.List;

/**
 * Backtest of one method. Every undefined metric is null and has a reason:
 * <ul>
 *   <li>{@code reason} — for WAPE, bias and σ_e: {@code TOO_FEW_WEEKS} (no points), {@code NO_DEMAND_IN_BACKTEST}
 *       (ΣA = 0; σ_e stays defined), null when WAPE is defined. Downstream this is the {@code wapeReason}.</li>
 *   <li>{@code maseReason} — for MASE only: {@code TOO_FEW_WEEKS} or {@code MASE_NO_BASELINE} (fewer than 2 weeks
 *       before the window, or no week-to-week change there), null when MASE is defined.</li>
 * </ul>
 * {@code alpha} is the α fitted at the last origin (SBA 0.1, MA4 null). Values are unrounded; callers round on output.
 * For {@code SES_SEASONAL} on a 104–116-week series the early origins have fewer than 104 weeks and are fitted as flat
 * SES (see {@link Forecasters}), so its WAPE then mixes flat and seasonal origins.
 */
public record BacktestResult(ForecastMethod method, Double alpha, List<BacktestPoint> points, Double wape, Double bias,
        Double mase, Double sigmaE, String reason, String maseReason) {

    public BacktestResult {
        points = List.copyOf(points);
    }
}
