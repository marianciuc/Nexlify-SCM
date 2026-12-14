package com.marianciuc.nexifly.analytics.forecast.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalDouble;

/** Candidates by demand class and choice by backtest WAPE (spec §5.5, §5.7). */
public final class MethodSelector {

    /** A simpler candidate whose WAPE is at most this far above the minimum wins. */
    public static final double TIE = 0.005;
    private static final double EPS = 1e-12;

    private MethodSelector() {
    }

    public static Selection select(WeeklySeries s, Classification c) {
        List<BacktestResult> results = candidates(c.demandClass(), s.length()).stream()
                .map(m -> Backtest.run(m, s))
                .toList();
        ForecastMethod method = choose(results);
        BacktestResult chosen = results.stream().filter(r -> r.method() == method).findFirst().orElseThrow();
        Double baseline = results.stream().filter(r -> r.method() == ForecastMethod.MA4).findFirst()
                .map(BacktestResult::wape).orElse(null);
        Fitted fitted = Forecasters.fit(method, s);
        return new Selection(method, fitted.alpha(), chosen, results, baseline, fitted);
    }

    /** MA4 always; SES (and SES_SEASONAL from 104 weeks) for SMOOTH/ERRATIC; SBA for INTERMITTENT/LUMPY. */
    static List<ForecastMethod> candidates(DemandClass c, int weeks) {
        List<ForecastMethod> list = new ArrayList<>(List.of(ForecastMethod.MA4));
        if (c == DemandClass.SMOOTH || c == DemandClass.ERRATIC) {
            list.add(ForecastMethod.SES);
            if (weeks >= SeasonalIndices.MIN_WEEKS) {
                list.add(ForecastMethod.SES_SEASONAL);
            }
        } else {
            list.add(ForecastMethod.SBA);
        }
        return list;
    }

    /**
     * Minimum WAPE; the simplest candidate within {@link #TIE} of it wins; no defined WAPE → MA4. The rule compares
     * unrounded WAPEs, so two values that look equal on screen after rounding (or 0.5 p.p. apart) may fall on either
     * side of it.
     */
    static ForecastMethod choose(List<BacktestResult> results) {
        OptionalDouble best = results.stream().filter(r -> r.wape() != null).mapToDouble(BacktestResult::wape).min();
        if (best.isEmpty()) {
            return ForecastMethod.MA4;
        }
        double min = best.getAsDouble();
        return results.stream()
                .filter(r -> r.wape() != null && r.wape() <= min + TIE + EPS)
                .map(BacktestResult::method)
                .min(Comparator.naturalOrder())
                .orElseThrow();
    }
}
