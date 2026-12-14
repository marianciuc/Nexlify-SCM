package com.marianciuc.nexifly.analytics.kpi;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class KpiMathTest {

    @Test
    void otifSevenOfTenIsSeventyPercentAndEmptySampleIsNull() { // T-AN-01
        assertThat(KpiMath.ratio(7, 10)).isEqualTo(0.7);
        assertThat(KpiMath.ratio(0, 0)).isNull();
    }

    @Test
    void buyerRiskReproducesPomorzeBudExample() { // T-RISK-01 / T-AN-08: 47.88 -> B
        KpiMath.BuyerRisk risk = KpiMath.buyerRisk("MEDIUM", 40, 0, 1, 9,
                new BigDecimal("6076.80"), new BigDecimal("7200.00"));
        assertThat(risk.score()).isEqualTo(47.88);
        assertThat(risk.tier()).isEqualTo("B");
        assertThat(risk.kKyb()).isEqualTo(0.5);
        assertThat(risk.kPay()).isCloseTo(0.2, within(1e-9));
    }

    @Test
    void newCompanyCannotBeBetterThanTierB() {
        KpiMath.BuyerRisk fresh = KpiMath.buyerRisk("LOW", 175, 0, 0, 5, BigDecimal.ZERO, BigDecimal.ZERO);
        assertThat(fresh.score()).isLessThanOrEqualTo(25);
        assertThat(fresh.tier()).isEqualTo("A");
        KpiMath.BuyerRisk young = KpiMath.buyerRisk("LOW", 10, 0, 0, 5, BigDecimal.ZERO, BigDecimal.ZERO);
        assertThat(young.score()).isLessThanOrEqualTo(25);
        assertThat(young.tier()).isEqualTo("B");
        assertThat(KpiMath.buyerRisk("HIGH", 0, 3, 3, 1, new BigDecimal("99999"), BigDecimal.ZERO).tier()).isEqualTo("D");
    }

    @Test
    void sellerScoreReproducesNote36Example() { // OTIF 0.95, cancels 2 %, disputes 3 %, ready 0.80 -> 94.5
        assertThat(KpiMath.sellerScore(0.95, 0.02, 0.03, 0.80)).isEqualTo(94.5);
    }

    @Test
    void abcUsesCumulativeRevenueShare() {
        List<KpiMath.Abc> classes = KpiMath.abc(List.of(new BigDecimal("700"), new BigDecimal("150"),
                new BigDecimal("100"), new BigDecimal("30"), new BigDecimal("20")));
        // cumulative share before item: 0, .70, .85, .95, .98
        assertThat(classes).containsExactly(KpiMath.Abc.A, KpiMath.Abc.A, KpiMath.Abc.B, KpiMath.Abc.C, KpiMath.Abc.C);
    }

    @Test
    void xyzThresholds() {
        assertThat(KpiMath.xyz(KpiMath.coefficientOfVariation(new double[]{10, 10, 10, 10}))).isEqualTo(KpiMath.Xyz.X);
        assertThat(KpiMath.xyz(0.4)).isEqualTo(KpiMath.Xyz.Y);
        assertThat(KpiMath.xyz(0.9)).isEqualTo(KpiMath.Xyz.Z);
        assertThat(KpiMath.coefficientOfVariation(new double[]{0, 0})).isNull();
        assertThat(KpiMath.coefficientOfVariation(new double[]{5, 15})).isCloseTo(0.5, within(1e-9));
    }

    @Test
    void deltaIsNullWithoutBase() {
        assertThat(KpiMath.deltaPct(new BigDecimal("110"), new BigDecimal("100"))).isEqualTo(10.0);
        assertThat(KpiMath.deltaPct(new BigDecimal("110"), BigDecimal.ZERO)).isNull();
        assertThat(KpiMath.deltaPct(null, new BigDecimal("1"))).isNull();
    }
}
