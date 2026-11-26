package com.marianciuc.nexifly.billing.commission;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Platform commission (vault 35 §4): base 3 %, category 2–5 %, min 1.00 PLN per order, proportional corrections. */
class CommissionCalculatorTest {

    private static final BigDecimal BASE = new BigDecimal("3.00");
    private static final BigDecimal MIN = new BigDecimal("1.00");

    private static CommissionCalculator.Line line(String net, String rate) {
        return new CommissionCalculator.Line(new BigDecimal(net), rate == null ? null : new BigDecimal(rate));
    }

    @Test
    void baseRateAppliesWithoutCategoryOverride() {
        CommissionCalculator.Result r = CommissionCalculator.forOrder(List.of(line("2648.00", null)), BASE, MIN);
        assertThat(r.commission()).isEqualByComparingTo("79.44"); // vault 35 §10 example
        assertThat(r.effectiveRatePct()).isEqualByComparingTo("3.00");
    }

    @Test
    void categoryRatesArePerLine() {
        CommissionCalculator.Result r = CommissionCalculator.forOrder(
                List.of(line("219.00", "3.00"), line("103.50", "3.50"), line("1000.00", "2.00"), line("500.00", "5.00")), BASE, MIN);
        // 6.57 + 3.62 (3.6225) + 20.00 + 25.00
        assertThat(r.commission()).isEqualByComparingTo("55.19");
        assertThat(r.goodsNet()).isEqualByComparingTo("1822.50");
        assertThat(r.effectiveRatePct()).isEqualByComparingTo("3.03");
    }

    @Test
    void minimumOnePlnPerOrder() {
        assertThat(CommissionCalculator.forOrder(List.of(line("20.00", "2.00")), BASE, MIN).commission())
                .isEqualByComparingTo("1.00");
        assertThat(CommissionCalculator.forOrder(List.of(line("0.00", null)), BASE, MIN).commission())
                .isEqualByComparingTo("0.00");
    }

    @Test
    void correctionReducesCommissionProportionally() {
        assertThat(CommissionCalculator.forCorrection(new BigDecimal("-77.00"), new BigDecimal("3.00")))
                .isEqualByComparingTo("-2.31");
        assertThat(CommissionCalculator.forCorrection(new BigDecimal("-12900.00"), new BigDecimal("3.16")))
                .isEqualByComparingTo("-407.64");
    }
}
