package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

/** Spec §5.5 and §14.2. */
class CrostonSbaTest {

    @Test
    void example14_2() {
        double[] y = {0, 0, 5, 0, 0, 0, 4, 0, 6};

        CrostonSba.Estimate e = CrostonSba.estimate(y, CrostonSba.ALPHA);

        assertThat(e.z()).isCloseTo(5.01, within(1e-9));
        assertThat(e.p()).isCloseTo(2.99, within(1e-9));
        assertThat(Round.r4(e.forecast())).isEqualTo(1.5918);
        assertThat(CrostonSba.forecast(y, 0.1)).isEqualTo(e.forecast());
    }

    @Test
    void noDemandIsZero() {
        assertThat(CrostonSba.forecast(new double[] {0, 0, 0}, 0.1)).isZero();
        assertThat(CrostonSba.forecast(new double[0], 0.1)).isZero();
    }

    @Test
    void singleSaleUsesItsWeekAsInterval() {
        // z = 8, p = 4 -> 0.95 * 8 / 4
        assertThat(CrostonSba.forecast(new double[] {0, 0, 0, 8, 0}, 0.1)).isCloseTo(1.9, within(1e-12));
    }
}
