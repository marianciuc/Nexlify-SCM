package com.marianciuc.nexifly.inventory.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Parity with frontend/src/api/catalog/seller-pricing-math.ts (expected values produced by the TS functions). */
class PricingMathTest {

    @ParameterizedTest(name = "applyMarkup({0}, {1}, {2}) = {3}")
    @CsvSource({
            "14.80, 25, 0.05, 18.50",
            "14.80, 25, 0.10, 18.50",
            "47.00, 30, 0.10, 61.10",
            "2.05, 20, 0.05, 2.45",
            "12.90, 18, 0.10, 15.20",
            "1.97, 25, 1.00, 2.00",
            "24.60, 30, 0.10, 32.00",
            "0.31, 25, 0.01, 0.39",
            "13.33, 17.5, 0.05, 15.65",
            "28.70, 22, 0.01, 35.01"
    })
    void applyMarkup(String cost, String pct, String rounding, String expected) {
        assertThat(PricingMath.applyMarkup(new BigDecimal(cost), new BigDecimal(pct), rounding).toPlainString())
                .isEqualTo(expected);
    }

    @ParameterizedTest(name = "minPriceFor({0}, {1}) = {2}")
    @CsvSource({
            "1.97, 5, 2.08",
            "14.80, 5, 15.58",
            "28.70, 5, 30.22",
            "47.00, 8, 51.09",
            "0.31, 5, 0.33",
            "13.90, 7.5, 15.03",
            "100, 5, 105.27"
    })
    void minPriceFor(String cost, String pct, String expected) {
        assertThat(PricingMath.minPriceFor(new BigDecimal(cost), new BigDecimal(pct)).toPlainString()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "marginPct({0}, {1}) = {2}")
    @CsvSource({
            "18.50, 14.80, 20.0",
            "29.90, 28.70, 4.0",
            "14.00, 13.90, 0.7",
            "16.50, 14.80, 10.3",
            "10, 12, -20.0",
            "2.07, 1.97, 4.8",
            "0, 1, 0.0",
            "13.33, 12.03, 9.8"
    })
    void marginPct(String price, String cost, double expected) {
        assertThat(PricingMath.marginPct(new BigDecimal(price), new BigDecimal(cost))).isEqualTo(expected);
    }

    @Test
    void belowMinimumUsesFivePercentThreshold() {
        assertThat(PricingMath.belowMinimum(new BigDecimal("29.90"), new BigDecimal("28.70"))).isTrue();
        assertThat(PricingMath.belowMinimum(new BigDecimal("15.58"), new BigDecimal("14.80"))).isFalse();
    }

    record R(String scope, String target) implements PricingMath.Rule {
    }

    @Test
    void ruleForPrefersProductThenCategoryPrefixThenAll() {
        R all = new R("all", null);
        R chem = new R("category", "Chemia");
        R product = new R("product", "off-1");
        List<R> rules = List.of(all, chem, product);
        assertThat(PricingMath.ruleFor("off-1", "Chemia profesjonalna › Odtłuszczacze", rules)).isSameAs(product);
        assertThat(PricingMath.ruleFor("off-2", "Chemia profesjonalna › Odtłuszczacze", rules)).isSameAs(chem);
        assertThat(PricingMath.ruleFor("off-2", "Opakowania › Folie", rules)).isSameAs(all);
        assertThat(PricingMath.ruleFor("off-2", "Opakowania › Folie", List.of(chem))).isNull();
    }

    @Test
    void statuses() {
        LocalDate today = LocalDate.of(2026, 11, 26);
        assertThat(PricingMath.contractStatus(today.minusDays(5), today.plusDays(5), false, today)).isEqualTo("ACTIVE");
        assertThat(PricingMath.contractStatus(today, today, false, today)).isEqualTo("ACTIVE");
        assertThat(PricingMath.contractStatus(today.plusDays(1), today.plusDays(5), false, today)).isEqualTo("SCHEDULED");
        assertThat(PricingMath.contractStatus(today.minusDays(5), today.minusDays(1), false, today)).isEqualTo("ENDED");
        assertThat(PricingMath.contractStatus(today.minusDays(5), today.plusDays(5), true, today)).isEqualTo("ENDED");
        assertThat(PricingMath.priceListStatus(null, true, today)).isEqualTo("DRAFT");
        assertThat(PricingMath.priceListStatus(today.minusDays(1), false, today)).isEqualTo("EXPIRED");
        assertThat(PricingMath.priceListStatus(null, false, today)).isEqualTo("ACTIVE");
    }
}
