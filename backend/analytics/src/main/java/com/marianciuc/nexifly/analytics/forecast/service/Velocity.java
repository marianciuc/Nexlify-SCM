package com.marianciuc.nexifly.analytics.forecast.service;

import java.time.LocalDate;
import java.util.Map;

/** Mean weekly demand over the last complete weeks; a week without a sale counts as 0. */
final class Velocity {

    private Velocity() {
    }

    /** Mean of {@code [direct, market]} over the {@code n} weeks ending with {@code asOfWeek}, not rounded. */
    static double raw(Map<LocalDate, double[]> weeks, LocalDate asOfWeek, int n) {
        LocalDate from = asOfWeek.minusWeeks(n - 1L);
        double sum = 0;
        for (Map.Entry<LocalDate, double[]> e : weeks.entrySet()) {
            if (!e.getKey().isBefore(from) && !e.getKey().isAfter(asOfWeek)) {
                sum += e.getValue()[0] + e.getValue()[1];
            }
        }
        return sum / n;
    }
}
