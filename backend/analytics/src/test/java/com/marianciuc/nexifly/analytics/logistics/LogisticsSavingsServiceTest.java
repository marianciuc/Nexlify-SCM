package com.marianciuc.nexifly.analytics.logistics;

import com.marianciuc.nexifly.commons.error.ValidationException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Range rules, fallback switch and the savings arithmetic (note 13 §3.1, T-AN-02). */
class LogisticsSavingsServiceTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-27T10:00:00Z"), ZoneOffset.UTC);

    static LogisticsSavingsService.RunSavings run(String id, String date, String source, String solo, String plan) {
        return new LogisticsSavingsService.RunSavings(id, LocalDate.parse(date), source, List.of("WAW1"), 5, 2, 0,
                solo == null ? null : new BigDecimal(solo), plan == null ? null : new BigDecimal(plan),
                solo == null || plan == null ? null : new BigDecimal(solo).subtract(new BigDecimal(plan)), null,
                new BigDecimal("100"), new BigDecimal("80"), new BigDecimal("90"), new BigDecimal("72"));
    }

    @SuppressWarnings("unchecked")
    static NamedParameterJdbcTemplate returning(List<LogisticsSavingsService.RunSavings> rows) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn((List) rows);
        return jdbc;
    }

    @Test
    void defaultsToTheCurrentMonthToDate() {
        NamedParameterJdbcTemplate jdbc = returning(List.of());
        var report = new LogisticsSavingsService(jdbc, CLOCK, false).savings(null, " ", null);
        assertThat(report.from()).isEqualTo(LocalDate.parse("2026-11-01"));
        assertThat(report.to()).isEqualTo(LocalDate.parse("2026-11-27"));
        assertThat(report.totals().runs()).isZero();
        assertThat(report.totals().savingsPct()).isNull();
        assertThat(report.series()).isEmpty();
        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).query(anyString(), params.capture(), any(RowMapper.class));
        assertThat(((MapSqlParameterSource) params.getValue()).getValue("depot")).isNull();
    }

    @Test
    void rejectsInvalidRanges() {
        LogisticsSavingsService service = new LogisticsSavingsService(returning(List.of()), CLOCK, false);
        assertThatThrownBy(() -> service.savings("2026-11-30", "2026-11-01", null))
                .isInstanceOf(ValidationException.class).hasMessageContaining("from must be");
        assertThatThrownBy(() -> service.savings("2025-01-01", "2026-11-01", null))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.savings("27.11.2026", null, null))
                .isInstanceOf(ValidationException.class).hasMessageContaining("ISO");
    }

    @Test
    void fallbackRunsAreExcludedUnlessSwitchedOn() { // T-AN-02
        List<LogisticsSavingsService.RunSavings> rows = List.of(run("1", "2026-11-02", "GRAPHHOPPER", "1000", "600"),
                run("2", "2026-11-02", "FALLBACK", "500", "700"), run("3", "2026-11-03", null, "400", "300"));
        var strict = new LogisticsSavingsService(returning(rows), CLOCK, false).savings("2026-11-01", "2026-11-30", null);
        assertThat(strict.excludedFallbackRuns()).isEqualTo(1);
        assertThat(strict.totals().savings()).isEqualByComparingTo("500");
        assertThat(strict.totals().savingsPct()).isEqualTo(0.3571);

        var local = new LogisticsSavingsService(returning(rows), CLOCK, true).savings("2026-11-01", "2026-11-30", "waw1");
        assertThat(local.fallbackRunsIncluded()).isTrue();
        assertThat(local.excludedFallbackRuns()).isZero();
        assertThat(local.depotId()).isEqualTo("WAW1");
        assertThat(local.totals().runs()).isEqualTo(3);
        assertThat(local.totals().savings()).isEqualByComparingTo("300");
        assertThat(local.series()).hasSize(2);
        assertThat(local.series().get(0).savings()).isEqualByComparingTo("200");
        assertThat(local.series().get(0).kmSaved()).isEqualByComparingTo("40");
        assertThat(local.series().get(0).co2KgSaved()).isEqualByComparingTo("36");
    }

    @Test
    void runsWithoutCostsDoNotDistortMoneyTotals() {
        var totals = LogisticsSavingsService.totals(List.of(run("1", "2026-11-02", "GRAPHHOPPER", null, "600"),
                run("2", "2026-11-02", "GRAPHHOPPER", "200", "100")));
        assertThat(totals.runs()).isEqualTo(2);
        assertThat(totals.soloCost()).isEqualByComparingTo("200");
        assertThat(totals.planCost()).isEqualByComparingTo("100");
        assertThat(totals.savingsPct()).isEqualTo(0.5);
        assertThat(LogisticsSavingsService.pct(BigDecimal.ONE, BigDecimal.ZERO)).isNull();
        assertThat(LogisticsSavingsService.pct(null, BigDecimal.TEN)).isNull();
    }
}
