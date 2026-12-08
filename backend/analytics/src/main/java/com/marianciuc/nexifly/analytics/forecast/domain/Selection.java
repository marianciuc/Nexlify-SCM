package com.marianciuc.nexifly.analytics.forecast.domain;

import java.util.List;

/**
 * The chosen method, its backtest, all candidates' backtests, the MA4 baseline WAPE and the method refitted on the whole
 * series ({@code alpha} = that fit's α).
 */
public record Selection(ForecastMethod method, Double alpha, BacktestResult chosen, List<BacktestResult> candidates,
        Double baselineWape, Fitted fitted) {

    public Selection {
        candidates = List.copyOf(candidates);
    }
}
