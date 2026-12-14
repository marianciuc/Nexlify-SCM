package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Spec §5.18, review focus 2: weeks are ISO Monday–Sunday weeks in Europe/Warsaw, a week's month is its Thursday's. */
class ForecastWeeksTest {

    @Test
    void sundayLateUtcAfterDstSwitchIsWarsawMonday() {
        assertThat(ForecastWeeks.weekOf(Instant.parse("2026-03-29T22:30:00Z"))).isEqualTo(LocalDate.of(2026, 3, 30));
    }

    @Test
    void sundayEveningUtcStaysInItsWeek() {
        assertThat(ForecastWeeks.weekOf(Instant.parse("2026-03-29T21:30:00Z"))).isEqualTo(LocalDate.of(2026, 3, 23));
    }

    @Test
    void beforeSwitchOffsetIsOneHour() {
        assertThat(ForecastWeeks.weekOf(Instant.parse("2026-03-22T23:30:00Z"))).isEqualTo(LocalDate.of(2026, 3, 23));
    }

    @Test
    void mondayAfterMidnightExcludesTheNewWeek() {
        LocalDate today = Instant.parse("2026-12-06T23:10:00Z").atZone(NexlifyTime.ZONE).toLocalDate();
        assertThat(today).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(ForecastWeeks.lastCompleteWeek(today)).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(ForecastWeeks.lastCompleteWeek(LocalDate.of(2026, 12, 13))).isEqualTo(LocalDate.of(2026, 11, 30));
    }

    @Test
    void monthOfWeekIsThursdays() {
        assertThat(ForecastWeeks.monthOf(LocalDate.of(2026, 6, 29))).isEqualTo(7);
        assertThat(ForecastWeeks.monthOf(LocalDate.of(2026, 4, 27))).isEqualTo(4);
    }

    @Test
    void weekOfDayIsItsMonday() {
        assertThat(ForecastWeeks.weekOf(LocalDate.of(2026, 12, 9))).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(ForecastWeeks.weekOf(LocalDate.of(2026, 12, 7))).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(ForecastWeeks.weekOf(LocalDate.of(2026, 12, 13))).isEqualTo(LocalDate.of(2026, 12, 7));
    }
}
