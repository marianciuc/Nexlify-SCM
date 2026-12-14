package com.marianciuc.nexifly.billing.settlement.cash;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;

/**
 * The "never below zero on any day" rule of a cash register (spec §5.3, M4). Only days that have documents are
 * visited: a day without movements ends with the balance of the previous one, so it cannot be the first negative day.
 * The loop is as long as the number of distinct document dates, never as long as a date span.
 */
public final class CashDays {

    /** The first day whose end balance is below zero, and that balance. */
    public record Shortfall(LocalDate day, BigDecimal balance) {
    }

    private CashDays() {
    }

    /** The first day (in date order) whose end balance {@code start + Σ net up to that day} is below zero. */
    public static Optional<LocalDate> firstNegativeDay(BigDecimal start, SortedMap<LocalDate, BigDecimal> netByDay) {
        return firstShortfall(start, netByDay).map(Shortfall::day);
    }

    /** As {@link #firstNegativeDay}, with the balance of that day. */
    public static Optional<Shortfall> firstShortfall(BigDecimal start, SortedMap<LocalDate, BigDecimal> netByDay) {
        BigDecimal running = start;
        for (Map.Entry<LocalDate, BigDecimal> day : netByDay.entrySet()) {
            running = running.add(day.getValue());
            if (running.signum() < 0) {
                return Optional.of(new Shortfall(day.getKey(), running));
            }
        }
        return Optional.empty();
    }
}
