package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Spec §5.15, §14.6, decision 7. */
class PriceStatsTest {

    @Test
    void example14_6() {
        BigDecimal p1 = PriceStats.unitPrice(new BigDecimal("498.00"), 40);
        BigDecimal p2 = PriceStats.unitPrice(new BigDecimal("780.00"), 60);
        assertThat(p1).isEqualTo(new BigDecimal("12.4500"));
        assertThat(p2).isEqualTo(new BigDecimal("13.0000"));

        BigDecimal avg = PriceStats.weightedAverage(List.of(new BigDecimal("498.00"), new BigDecimal("780.00")),
                List.of(40, 60));
        assertThat(avg).isEqualTo(new BigDecimal("12.7800"));
        assertThat(PriceStats.changePct(p2, p1)).isEqualTo(0.0442);
    }

    @Test
    void undefinedIsNull() {
        assertThat(PriceStats.changePct(new BigDecimal("1.0000"), null)).isNull();
        assertThat(PriceStats.changePct(new BigDecimal("1.0000"), new BigDecimal("0.0000"))).isNull();
        assertThat(PriceStats.changePct(null, new BigDecimal("1.0000"))).isNull();
        assertThat(PriceStats.unitPrice(new BigDecimal("1.00"), 0)).isNull();
        assertThat(PriceStats.weightedAverage(List.of(), List.of())).isNull();
    }

    @Test
    void roundsHalfUp() {
        assertThat(PriceStats.unitPrice(new BigDecimal("10.00"), 3)).isEqualTo(new BigDecimal("3.3333"));
        assertThat(PriceStats.unitPrice(new BigDecimal("0.00005"), 1)).isEqualTo(new BigDecimal("0.0001"));
    }

    @Test
    void weightedAverageGuardsBadInput() {
        assertThat(PriceStats.weightedAverage(List.of(new BigDecimal("1.00")), List.of(1, 2))).isNull();
        assertThat(PriceStats.weightedAverage(java.util.Arrays.asList((BigDecimal) null), List.of(1))).isNull();
        assertThat(PriceStats.weightedAverage(null, null)).isNull();
    }
}
