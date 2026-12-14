package com.marianciuc.nexifly.analytics.forecast.service;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

/**
 * A period of whole Warsaw days {@code from…to} inclusive of the analysis screens (spec §7.3): defaults to the last 90
 * days, at most three years, {@code from} not after {@code to}. Anything else is 400 {@code VALIDATION_FAILED}.
 */
public record AnalysisRange(LocalDate from, LocalDate to) {

    public static final int DEFAULT_DAYS = 90;

    /** An ISO date; blank or null = not given. */
    public static LocalDate parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(text.trim());
        } catch (DateTimeException e) {
            throw new BadRequestException("'" + text + "' is not a date (yyyy-MM-dd)");
        }
    }

    public static AnalysisRange resolve(LocalDate from, LocalDate to, LocalDate today) {
        LocalDate end = to != null ? to : today;
        LocalDate start = from != null ? from : end.minusDays(DEFAULT_DAYS - 1L);
        if (start.isAfter(end)) {
            throw new BadRequestException("from must not be after to");
        }
        if (end.isAfter(start.plusYears(3))) {
            throw new BadRequestException("the period must not be longer than 3 years");
        }
        return new AnalysisRange(start, end);
    }

    public long days() {
        return to.toEpochDay() - from.toEpochDay() + 1;
    }

    public Instant start() {
        return startOf(from);
    }

    public Instant endExclusive() {
        return startOf(to.plusDays(1));
    }

    /** The period of equal length right before this one. */
    public AnalysisRange previous() {
        return new AnalysisRange(from.minusDays(days()), from.minusDays(1));
    }

    static Instant startOf(LocalDate day) {
        return day.atStartOfDay(NexlifyTime.ZONE).toInstant();
    }
}
