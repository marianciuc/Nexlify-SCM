package com.marianciuc.nexifly.analytics.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;

import com.marianciuc.nexifly.commons.error.ValidationException;
import org.junit.jupiter.api.Test;

/** Business-calendar months in the platform time zone (note 13 §2). */
class MonthsTest {

    static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");
    final Clock clock = Clock.fixed(Instant.parse("2026-01-15T12:00:00Z"), WARSAW);

    @Test
    void monthBoundariesUseTheZone() {
        assertThat(Months.start(YearMonth.of(2026, 1), WARSAW)).isEqualTo(Instant.parse("2025-12-31T23:00:00Z"));
        assertThat(Months.end(YearMonth.of(2026, 3), WARSAW)).isEqualTo(Instant.parse("2026-03-31T22:00:00Z"));
    }

    @Test
    void lastMonthsAreOldestFirstAndCrossTheYear() {
        assertThat(Months.last(3, clock)).containsExactly(YearMonth.of(2025, 11), YearMonth.of(2025, 12),
                YearMonth.of(2026, 1));
    }

    @Test
    void periodDefaultsToTheCurrentMonthAndRejectsGarbage() {
        assertThat(Months.parse(null, clock)).isEqualTo(YearMonth.of(2026, 1));
        assertThat(Months.parse("  ", clock)).isEqualTo(YearMonth.of(2026, 1));
        assertThat(Months.parse(" 2025-07 ", clock)).isEqualTo(YearMonth.of(2025, 7));
        assertThatThrownBy(() -> Months.parse("07/2025", clock)).isInstanceOf(ValidationException.class);
    }
}
