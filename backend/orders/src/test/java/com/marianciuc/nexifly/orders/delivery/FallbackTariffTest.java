package com.marianciuc.nexifly.orders.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Orders fallback tariff (note 08 §4: Haversine × 1,3 × vehicle rate; note 21 vehicle table and fallback speeds).
 * Regression for ZAM/2026/11/1004: the flat 90 km leg gave 596,27 for a ~760 km route that logistic priced 2 178,46.
 */
class FallbackTariffTest {

    @Test
    void unknownDistanceKeepsTheWorkedExampleLegOfNote35() {
        FallbackTariff.Estimate e = FallbackTariff.estimate(250, null);
        assertThat(e.distanceKnown()).isFalse();
        assertThat(e.soloCostNet()).isEqualByComparingTo("619.50");
        assertThat(e.priceNet()).isEqualByComparingTo("596.27");
        assertThat(e.vehicle()).isNull();
    }

    @Test
    void vanUpToOneTonneUsesVanRatesAt60KmH() {
        // 50 km straight → 65,0 km road, 1,0833 h: 120 + 71,50 + 59,58 = 251,08
        FallbackTariff.Estimate e = FallbackTariff.estimate(250, 50.0);
        assertThat(e.vehicle()).isEqualTo("VAN_3_5T");
        assertThat(e.roadKm()).isEqualByComparingTo("65.0");
        assertThat(e.soloCostNet()).isEqualByComparingTo("251.08");
        assertThat(e.priceNet()).isEqualByComparingTo("241.66");
    }

    @Test
    void heavierShipmentsUseTrucksAt50KmHAndSeveralTrucksAboveCapacity() {
        // 100 km → 130 km, 2,6 h: 250 + 299 + 169 = 718,00 → 691,08
        FallbackTariff.Estimate one = FallbackTariff.estimate(2000, 100.0);
        assertThat(one.vehicle()).isEqualTo("TRUCK_12T");
        assertThat(one.soloCostNet()).isEqualByComparingTo("718.00");
        assertThat(one.priceNet()).isEqualByComparingTo("691.08");
        FallbackTariff.Estimate three = FallbackTariff.estimate(12000, 100.0);
        assertThat(three.vehicle()).isEqualTo("3 × TRUCK_12T");
        assertThat(three.soloCostNet()).isEqualByComparingTo("2154.00");
    }

    @Test
    void longRoutesAreNoLongerPricedAsTheFlatLeg() {
        // ZAM/2026/11/1004: ~585 km straight line (logistic: 759,4 km road) — flat leg 596,27, now distance-based
        FallbackTariff.Estimate e = FallbackTariff.estimate(250, 585.0);
        assertThat(e.roadKm()).isEqualByComparingTo("760.5");
        assertThat(e.priceNet()).isGreaterThan(new java.math.BigDecimal("1500"));
    }
}
