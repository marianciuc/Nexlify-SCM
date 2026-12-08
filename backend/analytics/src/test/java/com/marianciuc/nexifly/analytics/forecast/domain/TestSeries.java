package com.marianciuc.nexifly.analytics.forecast.domain;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.function.IntToDoubleFunction;

/** Deterministic test series. */
final class TestSeries {

    /** A Monday whose Thursday is 2024-01-04 (January). */
    static final LocalDate MON_2024_01_01 = LocalDate.of(2024, 1, 1);

    /** Multiplicative monthly profile, distinct per month (index 0 = January). */
    static final double[] PROFILE = {0.6, 0.7, 0.9, 1.0, 1.3, 1.5, 1.4, 1.2, 1.0, 0.9, 0.8, 0.7};

    private TestSeries() {
    }

    static WeeklySeries of(LocalDate first, double... values) {
        return new WeeklySeries(first, values);
    }

    static WeeklySeries generate(LocalDate first, int weeks, IntToDoubleFunction valueAt) {
        double[] v = new double[weeks];
        for (int i = 0; i < weeks; i++) {
            v[i] = valueAt.applyAsDouble(i);
        }
        return new WeeklySeries(first, v);
    }

    static WeeklySeries constant(int weeks, double value) {
        double[] v = new double[weeks];
        Arrays.fill(v, value);
        return new WeeklySeries(MON_2024_01_01, v);
    }

    /** Pure multiplicative seasonality: 20 × PROFILE[month of the week]. */
    static WeeklySeries seasonal(int weeks) {
        return generate(MON_2024_01_01, weeks,
                i -> 20 * PROFILE[ForecastWeeks.monthOf(MON_2024_01_01.plusWeeks(i)) - 1]);
    }

    /** Seasonal with a deterministic wobble, so every method has some error. */
    static WeeklySeries noisySeasonal(int weeks) {
        return generate(MON_2024_01_01, weeks,
                i -> 20 * PROFILE[ForecastWeeks.monthOf(MON_2024_01_01.plusWeeks(i)) - 1] + ((i * 7) % 5) - 2);
    }
}
