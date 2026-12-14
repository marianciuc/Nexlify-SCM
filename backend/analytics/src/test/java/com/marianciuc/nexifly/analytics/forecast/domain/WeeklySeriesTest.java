package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WeeklySeriesTest {

    private static final LocalDate W1 = LocalDate.of(2026, 1, 5);

    @Test
    void startsAtFirstDemandFillsGapsAndDropsWeeksAfterAsOf() {
        WeeklySeries s = WeeklySeries.build(Map.of(
                W1, 3.0,
                W1.plusWeeks(2), 4.0,
                W1.plusWeeks(5), 9.0), W1.plusWeeks(3), WeeklySeries.MAX_WEEKS);

        assertThat(s.firstWeek()).isEqualTo(W1);
        assertThat(s.values()).containsExactly(3.0, 0.0, 4.0, 0.0);
        assertThat(s.length()).isEqualTo(4);
        assertThat(s.weekAt(3)).isEqualTo(W1.plusWeeks(3));
    }

    @Test
    void zeroWeeksDoNotStartTheSeriesAndDaysAreBucketedToMonday() {
        WeeklySeries s = WeeklySeries.build(Map.of(
                W1, 0.0,
                W1.plusWeeks(1).plusDays(2), 2.0,
                W1.plusWeeks(1), 1.5), W1.plusWeeks(2), 156);

        assertThat(s.firstWeek()).isEqualTo(W1.plusWeeks(1));
        assertThat(s.values()).containsExactly(3.5, 0.0);
    }

    @Test
    void cappedAtMaxWeeks() {
        WeeklySeries s = WeeklySeries.build(Map.of(W1, 3.0, W1.plusWeeks(2), 4.0), W1.plusWeeks(3), 3);

        assertThat(s.firstWeek()).isEqualTo(W1.plusWeeks(1));
        assertThat(s.values()).containsExactly(0.0, 4.0, 0.0);
    }

    @Test
    void noDemandIsEmpty() {
        WeeklySeries s = WeeklySeries.build(Map.of(W1, 0.0, W1.plusWeeks(9), 5.0), W1.plusWeeks(3), 156);

        assertThat(s.length()).isZero();
        assertThat(s.firstWeek()).isEqualTo(W1.plusWeeks(4));
    }

    @Test
    void prefixKeepsTheStartAndCopies() {
        WeeklySeries s = new WeeklySeries(W1, new double[] {1, 2, 3});
        WeeklySeries p = s.prefix(2);

        assertThat(p.firstWeek()).isEqualTo(W1);
        assertThat(p.values()).containsExactly(1.0, 2.0);
        p.values()[0] = 99;
        assertThat(s.values()[0]).isEqualTo(1.0);
    }

    @Test
    void equalityComparesValues() {
        WeeklySeries a = new WeeklySeries(W1, new double[] {1, 2});
        WeeklySeries b = new WeeklySeries(W1, new double[] {1, 2});

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a.toString()).contains("[1.0, 2.0]");
        assertThat(a).isNotEqualTo(new WeeklySeries(W1, new double[] {1, 3}));
        assertThat(a).isNotEqualTo(new WeeklySeries(W1.plusWeeks(1), new double[] {1, 2}));
        assertThat(a).isNotEqualTo("x");
    }
}
