package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Spec §5.14. */
class StockHealthRulesTest {

    @Test
    void dead() {
        assertThat(StockHealthRules.status(5, 90, 90, 100.0, 400)).isEqualTo(StockHealthStatus.DEAD);
        assertThat(StockHealthRules.status(0, 200, 90, null, 400)).isNotEqualTo(StockHealthStatus.DEAD);
        // never sold: the age of the stock counts
        assertThat(StockHealthRules.status(5, null, 90, null, 120)).isEqualTo(StockHealthStatus.DEAD);
    }

    @Test
    void slow() {
        assertThat(StockHealthRules.status(100, 10, 90, 26.5, 400)).isEqualTo(StockHealthStatus.SLOW);
        assertThat(StockHealthRules.status(100, 10, 90, 26.0, 400)).isEqualTo(StockHealthStatus.ACTIVE);
    }

    @Test
    void newProduct() {
        assertThat(StockHealthRules.status(10, 5, 90, 3.0, 29)).isEqualTo(StockHealthStatus.NEW);
        assertThat(StockHealthRules.status(10, 5, 90, 3.0, 30)).isEqualTo(StockHealthStatus.ACTIVE);
    }

    @Test
    void active() {
        assertThat(StockHealthRules.status(10, 5, 90, null, null)).isEqualTo(StockHealthStatus.ACTIVE);
    }

    @Test
    void trend() {
        assertThat(StockHealthRules.trend(15.0, 10.0)).isEqualTo(0.5);
        assertThat(StockHealthRules.trend(5.0, 0.0)).isNull();
    }
}
