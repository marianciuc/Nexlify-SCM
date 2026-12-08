package com.marianciuc.nexifly.billing.settlement.report;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.marianciuc.nexifly.billing.common.Amounts;

/**
 * The statutory-interest estimate of spec §5.11.4: {@code open × Σ(rate × days) / (100 × 365)} over the days
 * {@code due+1 … today}, rounded HALF_UP to 2 places once, at the end. Computed per rate segment, never per day, so a
 * decades-old due date costs the same as yesterday's. Any overdue day without a rate gives no estimate.
 */
public final class InterestEstimator {

    private static final BigDecimal DIVISOR = BigDecimal.valueOf(100L * 365L);

    private InterestEstimator() {
    }

    /** A rate valid from {@code validFrom}; it covers exactly the half-year {@code [validFrom, validFrom + 6 months)} (decision 10). */
    public record Rate(LocalDate validFrom, BigDecimal ratePct) {
    }

    /** A rate over an explicit inclusive day range. */
    record Segment(LocalDate from, LocalDate toInclusive, BigDecimal ratePct) {
    }

    /** {@code 0.00} when nothing is open or not overdue; empty when a day has no rate. */
    public static Optional<BigDecimal> estimate(BigDecimal open, LocalDate due, LocalDate today, List<Rate> rates) {
        return estimateBySegments(open, due, today, rates.stream()
                .map(r -> new Segment(r.validFrom(), r.validFrom().plusMonths(6).minusDays(1), r.ratePct())).toList());
    }

    /** As {@link #estimate} over explicit segments (the half-year rule is the caller's). Overlaps count a day once. */
    static Optional<BigDecimal> estimateBySegments(BigDecimal open, LocalDate due, LocalDate today,
                                                   List<Segment> segments) {
        if (open.signum() <= 0 || !today.isAfter(due)) {
            return Optional.of(Amounts.ZERO);
        }
        BigDecimal weighted = BigDecimal.ZERO;
        LocalDate cursor = due.plusDays(1);
        for (Segment s : segments.stream().sorted(Comparator.comparing(Segment::from)).toList()) {
            if (s.toInclusive().isBefore(cursor)) {
                continue;
            }
            if (s.from().isAfter(cursor)) {
                return Optional.empty();
            }
            LocalDate end = s.toInclusive().isBefore(today) ? s.toInclusive() : today;
            long days = ChronoUnit.DAYS.between(cursor, end) + 1;
            weighted = weighted.add(s.ratePct().multiply(BigDecimal.valueOf(days)));
            cursor = end.plusDays(1);
            if (cursor.isAfter(today)) {
                break;
            }
        }
        if (!cursor.isAfter(today)) {
            return Optional.empty();
        }
        return Optional.of(open.multiply(weighted).divide(DIVISOR, 2, RoundingMode.HALF_UP));
    }
}
