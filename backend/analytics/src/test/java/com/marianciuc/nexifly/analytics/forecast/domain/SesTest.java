package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

/** Spec §5.5 and §14.1. */
class SesTest {

    private static final double[] Y = {10, 12, 8, 11, 9, 14};

    @Test
    void example14_1Levels() {
        double[] levels = Ses.levels(Y, 0.2);

        assertThat(levels).containsExactly(new double[] {10.0, 10.4, 9.92, 10.136, 9.9088, 10.72704}, within(1e-9));
        assertThat(Round.q2(levels[levels.length - 1])).isEqualTo(10.73);
    }

    @Test
    void example14_1OneStepSse() {
        // e = 2, -2.4, 1.08, -1.136, 4.0912
        assertThat(Ses.oneStepSse(Y, 0.2)).isCloseTo(28.95481344, within(1e-9));
    }

    @Test
    void bestAlphaPicksMinimumSseSmallerOnTie() {
        // a step from 0 to 10: the faster the level follows, the smaller the error -> 0.5
        assertThat(Ses.bestAlpha(new double[] {0, 0, 0, 10, 10, 10, 10, 10})).isEqualTo(0.5);
        // a flat series: every alpha has SSE 0 -> the smallest one
        assertThat(Ses.bestAlpha(new double[] {7, 7, 7, 7, 7})).isEqualTo(0.1);
        // fewer than two weeks: no one-step error at all
        assertThat(Ses.bestAlpha(new double[] {7})).isEqualTo(0.1);
        assertThat(Ses.oneStepSse(new double[0], 0.3)).isZero();
        assertThat(Ses.levels(new double[0], 0.3)).isEmpty();
    }

    @Test
    void roundingIsHalfUp() {
        assertThat(Round.q2(2.675)).isEqualTo(2.68);
        assertThat(Round.q2(-1.005)).isEqualTo(-1.01);
        assertThat(Round.r4(0.20735)).isEqualTo(0.2074);
    }
}
