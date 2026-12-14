package com.marianciuc.nexifly.integration.fx;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class MockFxRateSourceTest {

    final MockFxRateSource mock = new MockFxRateSource();

    @Test
    void ratesAreDeterministicAndDifferByDay() {
        FxRate a = mock.fetch("EUR", LocalDate.of(2026, 12, 11)).orElseThrow();
        assertThat(mock.fetch("EUR", LocalDate.of(2026, 12, 11)).orElseThrow()).isEqualTo(a);
        assertThat(mock.fetch("EUR", LocalDate.of(2026, 12, 10)).orElseThrow().mid()).isNotEqualByComparingTo(a.mid());
        assertThat(a.mid().scale()).isEqualTo(4);
        assertThat(mock.fetch("XDR", LocalDate.of(2026, 12, 11)).orElseThrow().mid()).isPositive();   // unknown base: 1.0000
        assertThat(mock.mode()).isEqualTo("MOCK");
    }

    @Test
    void weekendsAndPolishHolidaysHaveNoTable() {
        assertThat(mock.fetch("EUR", LocalDate.of(2026, 12, 12))).isEmpty();      // Saturday
        assertThat(mock.fetch("EUR", LocalDate.of(2026, 12, 13))).isEmpty();      // Sunday
        assertThat(mock.fetch("EUR", LocalDate.of(2026, 12, 25))).isEmpty();      // Christmas
        assertThat(mock.fetch("EUR", LocalDate.of(2026, 4, 6))).isEmpty();        // Easter Monday 2026
        assertThat(mock.fetch("EUR", LocalDate.of(2026, 6, 4))).isEmpty();        // Corpus Christi 2026
        assertThat(mock.fetch("EUR", LocalDate.of(2026, 6, 5))).isPresent();      // the day after
    }
}
