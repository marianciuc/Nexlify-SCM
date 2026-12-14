package com.marianciuc.nexifly.billing.settlement.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.marianciuc.nexifly.billing.settlement.report.InterestEstimator.Rate;
import com.marianciuc.nexifly.billing.settlement.report.InterestEstimator.Segment;
import org.junit.jupiter.api.Test;

class InterestEstimatorTest {

    private static final BigDecimal OPEN = new BigDecimal("1000.00");

    private static Segment seg(String from, String to, String pct) {
        return new Segment(LocalDate.parse(from), LocalDate.parse(to), new BigDecimal(pct));
    }

    /** Spec 14.4: 30 days at 14 % = 11.51; with 13 % from 04-01: 21 days at 14 % + 9 days at 13 % = 11.26. */
    @Test
    void example14_4() {
        LocalDate due = LocalDate.parse("2026-03-10");
        LocalDate today = LocalDate.parse("2026-04-09");
        assertThat(InterestEstimator.estimateBySegments(OPEN, due, today, List.of(seg("2026-01-01", "2026-12-31", "14.00"))))
                .contains(new BigDecimal("11.51"));
        assertThat(InterestEstimator.estimateBySegments(OPEN, due, today,
                List.of(seg("2026-01-01", "2026-03-31", "14.00"), seg("2026-04-01", "2026-12-31", "13.00"))))
                .contains(new BigDecimal("11.26"));
    }

    @Test
    void uncoveredDayGivesEmpty() {
        LocalDate due = LocalDate.parse("2026-03-10");
        LocalDate today = LocalDate.parse("2026-04-09");
        // gap on 04-01 .. 04-09 (the rate ends 03-31)
        assertThat(InterestEstimator.estimateBySegments(OPEN, due, today, List.of(seg("2026-01-01", "2026-03-31", "14.00"))))
                .isEmpty();
        // starts after the first overdue day
        assertThat(InterestEstimator.estimateBySegments(OPEN, due, today, List.of(seg("2026-03-12", "2026-12-31", "14.00"))))
                .isEmpty();
        // a hole between two segments
        assertThat(InterestEstimator.estimateBySegments(OPEN, due, today,
                List.of(seg("2026-01-01", "2026-03-20", "14.00"), seg("2026-03-25", "2026-12-31", "14.00")))).isEmpty();
        assertThat(InterestEstimator.estimateBySegments(OPEN, due, today, List.of())).isEmpty();
        assertThat(InterestEstimator.estimate(OPEN, due, today, List.of())).isEmpty();
    }

    @Test
    void notOverdueIsZero() {
        LocalDate day = LocalDate.parse("2026-03-10");
        assertThat(InterestEstimator.estimate(OPEN, day, day, List.of())).contains(new BigDecimal("0.00"));
        assertThat(InterestEstimator.estimate(OPEN, day.plusDays(1), day, List.of())).contains(new BigDecimal("0.00"));
        assertThat(InterestEstimator.estimate(BigDecimal.ZERO, day.minusDays(5), day, List.of()))
                .contains(new BigDecimal("0.00"));
        assertThat(InterestEstimator.estimate(new BigDecimal("-5.00"), day.minusDays(5), day, List.of()))
                .contains(new BigDecimal("0.00"));
    }

    @Test
    void aRateCoversExactlyItsHalfYear() {
        List<Rate> rates = List.of(new Rate(LocalDate.parse("2026-01-01"), new BigDecimal("14.00")),
                new Rate(LocalDate.parse("2026-07-01"), new BigDecimal("13.75")));
        // 06-30 is the last day of the first rate, 07-01 the first of the second
        assertThat(InterestEstimator.estimate(OPEN, LocalDate.parse("2026-06-29"), LocalDate.parse("2026-06-30"), rates))
                .contains(new BigDecimal("0.38"));
        assertThat(InterestEstimator.estimate(OPEN, LocalDate.parse("2026-06-30"), LocalDate.parse("2026-07-01"), rates))
                .contains(new BigDecimal("0.38"));
        // the half-year after the last rate is not covered
        assertThat(InterestEstimator.estimate(OPEN, LocalDate.parse("2026-12-30"), LocalDate.parse("2027-01-01"), rates))
                .isEmpty();
        // before the first rate
        assertThat(InterestEstimator.estimate(OPEN, LocalDate.parse("2025-12-30"), LocalDate.parse("2026-01-02"), rates))
                .isEmpty();
    }

    @Test
    void decadesOverdueComputedBySegments() {
        List<Rate> rates = List.of(
                new Rate(LocalDate.parse("2024-01-01"), new BigDecimal("15.75")),
                new Rate(LocalDate.parse("2024-07-01"), new BigDecimal("15.75")),
                new Rate(LocalDate.parse("2025-01-01"), new BigDecimal("15.75")),
                new Rate(LocalDate.parse("2025-07-01"), new BigDecimal("15.25")),
                new Rate(LocalDate.parse("2026-01-01"), new BigDecimal("14.00")),
                new Rate(LocalDate.parse("2026-07-01"), new BigDecimal("13.75")));
        LocalDate due = LocalDate.parse("2024-01-01");
        LocalDate today = LocalDate.parse("2026-12-07");
        // the hand sum: days of each half-year after the due day, by calendar arithmetic
        long d1 = ChronoUnit.DAYS.between(due, LocalDate.parse("2024-06-30"));      // 01-02 .. 06-30
        long d2 = ChronoUnit.DAYS.between(LocalDate.parse("2024-06-30"), LocalDate.parse("2024-12-31"));
        long d3 = ChronoUnit.DAYS.between(LocalDate.parse("2024-12-31"), LocalDate.parse("2025-06-30"));
        long d4 = ChronoUnit.DAYS.between(LocalDate.parse("2025-06-30"), LocalDate.parse("2025-12-31"));
        long d5 = ChronoUnit.DAYS.between(LocalDate.parse("2025-12-31"), LocalDate.parse("2026-06-30"));
        long d6 = ChronoUnit.DAYS.between(LocalDate.parse("2026-06-30"), today);
        assertThat(d1 + d2 + d3 + d4 + d5 + d6).isEqualTo(ChronoUnit.DAYS.between(due, today));
        BigDecimal sum = BigDecimal.valueOf(d1).multiply(new BigDecimal("15.75"))
                .add(BigDecimal.valueOf(d2).multiply(new BigDecimal("15.75")))
                .add(BigDecimal.valueOf(d3).multiply(new BigDecimal("15.75")))
                .add(BigDecimal.valueOf(d4).multiply(new BigDecimal("15.25")))
                .add(BigDecimal.valueOf(d5).multiply(new BigDecimal("14.00")))
                .add(BigDecimal.valueOf(d6).multiply(new BigDecimal("13.75")))
                .multiply(OPEN);
        BigDecimal expected = sum.divide(BigDecimal.valueOf(36_500), 2, RoundingMode.HALF_UP);

        long start = System.nanoTime();
        var result = InterestEstimator.estimate(OPEN, due, today, rates);
        long millis = (System.nanoTime() - start) / 1_000_000;

        assertThat(result).contains(expected);
        assertThat(millis).as("computed by segments, not per day").isLessThan(50);
    }

    @Test
    void anAbsurdDueDateStillRunsBySegments() {
        // year 0001 .. today: no segment covers it, the answer is empty at once
        long start = System.nanoTime();
        assertThat(InterestEstimator.estimate(OPEN, LocalDate.of(1, 1, 1), LocalDate.parse("2026-12-07"),
                List.of(new Rate(LocalDate.parse("2026-01-01"), new BigDecimal("14.00"))))).isEmpty();
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(50);
    }

    @Test
    void overlappingSegmentsCountEachDayOnce() {
        LocalDate due = LocalDate.parse("2026-03-10");
        LocalDate today = LocalDate.parse("2026-04-09");
        assertThat(InterestEstimator.estimateBySegments(OPEN, due, today,
                List.of(seg("2026-01-01", "2026-12-31", "14.00"), seg("2026-02-01", "2026-12-31", "99.00"))))
                .contains(new BigDecimal("11.51"));
    }
}
