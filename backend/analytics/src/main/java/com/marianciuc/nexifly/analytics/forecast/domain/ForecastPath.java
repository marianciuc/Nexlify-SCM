package com.marianciuc.nexifly.analytics.forecast.domain;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** The forecast for the next weeks with the 80 % interval F ± 1.2816·σ_e·√h, lower bound ≥ 0 (spec §5.5). */
public final class ForecastPath {

    public static final double Z80 = 1.2816;
    public static final int HORIZON = 12;

    private ForecastPath() {
    }

    /** σ_e null (no backtest) → bounds equal the value. */
    public static List<ForecastPoint> of(Fitted f, LocalDate firstFutureWeek, Double sigmaE, int horizon) {
        List<ForecastPoint> path = new ArrayList<>(horizon);
        for (int h = 1; h <= horizon; h++) {
            LocalDate week = firstFutureWeek.plusWeeks(h - 1L);
            double value = f.valueFor(week);
            double half = sigmaE == null ? 0 : Z80 * sigmaE * Math.sqrt(h);
            path.add(new ForecastPoint(week, Round.q2(value), Round.q2(Math.max(0, value - half)),
                    Round.q2(value + half)));
        }
        return List.copyOf(path);
    }
}
