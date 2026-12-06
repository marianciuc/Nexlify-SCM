package com.marianciuc.nexifly.inventory.trade.price;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class PriceRulesTest {

    @Test
    void exponentAtTheEdgeOfIntIsRejectedWithoutScaling() {
        // precision - scale overflows an int here; the check must not wrap around and reach setScale
        BigDecimal huge = new BigDecimal("1e2147483647");
        assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
                assertThatThrownBy(() -> PriceRules.netPrice(huge)).hasMessageContaining("too large"));
    }

    @Test
    void absurdNumberOfDecimalsIsRejectedWithoutScaling() {
        BigDecimal tiny = new BigDecimal("1e-2000000000");
        assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
                assertThatThrownBy(() -> PriceRules.netPrice(tiny)).hasMessageContaining("decimal places"));
    }

    @Test
    void twelveDecimalsAreRounded() {
        assertThat(PriceRules.netPrice(new BigDecimal("0.000049999999"))).isEqualTo(new BigDecimal("0.0000"));
    }

    @Test
    void priceIsScaledToFourDecimals() {
        assertThat(PriceRules.netPrice(new BigDecimal("12.34565"))).isEqualTo(new BigDecimal("12.3457"));
    }
}
