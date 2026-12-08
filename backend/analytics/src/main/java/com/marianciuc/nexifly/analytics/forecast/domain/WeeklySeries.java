package com.marianciuc.nexifly.analytics.forecast.domain;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Consecutive weekly demand starting at {@code firstWeek} (a Monday), gaps filled with 0. An empty series (no demand)
 * has {@code firstWeek} = the week after {@code asOfWeek}.
 */
public record WeeklySeries(LocalDate firstWeek, double[] values) {

    /** Longest history used: three years. */
    public static final int MAX_WEEKS = 156;

    /**
     * Start = the earliest week with demand (&gt; 0), but not earlier than {@code asOfWeek − (maxWeeks − 1)} weeks; weeks
     * after {@code asOfWeek} are dropped; keys are bucketed to their Monday and summed.
     */
    public static WeeklySeries build(Map<LocalDate, Double> byWeek, LocalDate asOfWeek, int maxWeeks) {
        LocalDate end = ForecastWeeks.weekOf(asOfWeek);
        LocalDate floor = end.minusWeeks(maxWeeks - 1L);
        TreeMap<LocalDate, Double> weeks = new TreeMap<>();
        byWeek.forEach((day, qty) -> {
            LocalDate week = ForecastWeeks.weekOf(day);
            if (!week.isAfter(end)) {
                weeks.merge(week, qty, Double::sum);
            }
        });
        LocalDate firstSale = weeks.entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse(null);
        if (firstSale == null) {
            return new WeeklySeries(end.plusWeeks(1), new double[0]);
        }
        LocalDate first = firstSale.isBefore(floor) ? floor : firstSale;
        double[] values = new double[(int) ChronoUnit.WEEKS.between(first, end) + 1];
        weeks.tailMap(first, true).forEach((week, qty) -> values[(int) ChronoUnit.WEEKS.between(first, week)] = qty);
        return new WeeklySeries(first, values);
    }

    public int length() {
        return values.length;
    }

    public LocalDate weekAt(int i) {
        return firstWeek.plusWeeks(i);
    }

    /** The first {@code n} weeks (a copy). */
    public WeeklySeries prefix(int n) {
        return new WeeklySeries(firstWeek, Arrays.copyOf(values, n));
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof WeeklySeries s && firstWeek.equals(s.firstWeek) && Arrays.equals(values, s.values);
    }

    @Override
    public int hashCode() {
        return Objects.hash(firstWeek, Arrays.hashCode(values));
    }

    @Override
    public String toString() {
        return "WeeklySeries[firstWeek=" + firstWeek + ", values=" + Arrays.toString(values) + "]";
    }
}
