package com.marianciuc.nexifly.logistic.common;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/** Planning works in Europe/Warsaw local time (cut-off 14:00, shift 06:00, windows `HH:mm`). */
public final class TimeSupport {

    public static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("dd.MM");

    private TimeSupport() {
    }

    public static LocalDate today(Clock clock) {
        return LocalDate.now(clock.withZone(ZONE));
    }

    public static String hhmm(Instant instant) {
        return instant == null ? null : HHMM.format(instant.atZone(ZONE));
    }

    /** Seconds after local midnight of {@code date} → `HH:mm` (values beyond 24 h are clamped to 23:59). */
    public static String hhmm(double secondsOfDay) {
        int total = (int) Math.round(secondsOfDay / 60.0);
        total = Math.max(0, Math.min(total, 23 * 60 + 59));
        return String.format("%02d:%02d", total / 60, total % 60);
    }

    public static int minutes(String hhmm) {
        if (hhmm == null || hhmm.length() < 4) {
            return 0;
        }
        String[] p = hhmm.split(":");
        return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
    }

    public static String hhmmOfMinutes(int minutes) {
        int m = Math.max(0, Math.min(minutes, 23 * 60 + 59));
        return String.format("%02d:%02d", m / 60, m % 60);
    }

    /** Seconds after local midnight of {@code date}; negative / > 86 400 for other days. */
    public static double secondsOfDay(Instant instant, LocalDate date) {
        return instant.getEpochSecond() - date.atStartOfDay(ZONE).toEpochSecond();
    }

    public static Instant at(LocalDate date, double secondsOfDay) {
        return date.atStartOfDay(ZONE).toInstant().plusSeconds((long) secondsOfDay);
    }

    public static Instant at(LocalDate date, LocalTime time) {
        return ZonedDateTime.of(date, time, ZONE).toInstant();
    }

    public static Instant at(LocalDate date, String hhmm) {
        return at(date, LocalTime.parse(hhmm));
    }

    public static String dayMonth(LocalDate date) {
        return DAY_MONTH.format(date);
    }

    public static LocalDate nextWorkday(LocalDate date) {
        LocalDate next = date.plusDays(1);
        while (next.getDayOfWeek() == DayOfWeek.SATURDAY || next.getDayOfWeek() == DayOfWeek.SUNDAY) {
            next = next.plusDays(1);
        }
        return next;
    }
}
