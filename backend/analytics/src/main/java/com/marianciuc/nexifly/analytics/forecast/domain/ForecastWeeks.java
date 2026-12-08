package com.marianciuc.nexifly.analytics.forecast.domain;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

/** ISO weeks Monday–Sunday in Europe/Warsaw (spec §5.18); a week is identified by its Monday. */
public final class ForecastWeeks {

    private ForecastWeeks() {
    }

    /** The Monday of the Warsaw week containing the instant. */
    public static LocalDate weekOf(Instant at) {
        return weekOf(at.atZone(NexlifyTime.ZONE).toLocalDate());
    }

    /** The Monday of the week containing the day. */
    public static LocalDate weekOf(LocalDate day) {
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /** The last complete week before today's (the running week never enters fitting or backtesting). */
    public static LocalDate lastCompleteWeek(LocalDate today) {
        return weekOf(today).minusDays(7);
    }

    /** Month (1–12) of the week, taken from its Thursday as in ISO. */
    public static int monthOf(LocalDate weekStart) {
        return weekStart.plusDays(3).getMonthValue();
    }
}
