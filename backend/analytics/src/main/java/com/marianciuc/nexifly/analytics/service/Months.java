package com.marianciuc.nexifly.analytics.service;

import com.marianciuc.nexifly.commons.error.ValidationException;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/** Calendar helpers in the platform time zone (business dates, note 13 §2). */
final class Months {

    private Months() {
    }

    static Instant start(YearMonth month, ZoneId zone) {
        return month.atDay(1).atStartOfDay(zone).toInstant();
    }

    static Instant end(YearMonth month, ZoneId zone) {
        return start(month.plusMonths(1), zone);
    }

    /** Last {@code count} months, oldest first, ending with the current month. */
    static List<YearMonth> last(int count, Clock clock) {
        YearMonth now = YearMonth.now(clock);
        List<YearMonth> months = new ArrayList<>(count);
        for (int i = count - 1; i >= 0; i--) {
            months.add(now.minusMonths(i));
        }
        return months;
    }

    static YearMonth parse(String period, Clock clock) {
        if (period == null || period.isBlank()) {
            return YearMonth.now(clock);
        }
        try {
            return YearMonth.parse(period.trim());
        } catch (DateTimeParseException e) {
            throw new ValidationException("ANALYTICS_INVALID_PERIOD", "period must be YYYY-MM");
        }
    }
}
