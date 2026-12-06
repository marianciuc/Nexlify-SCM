package com.marianciuc.nexifly.inventory.product;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class GtinTest {

    @Test
    void acceptsValidCodesOfEveryLength() {
        assertThat(Gtin.isValid("5901234123457")).isTrue();     // GTIN-13
        assertThat(Gtin.isValid("96385074")).isTrue();          // GTIN-8
        assertThat(Gtin.isValid("036000291452")).isTrue();      // GTIN-12
        assertThat(Gtin.isValid("15901234123454")).isTrue();    // GTIN-14
    }

    @Test
    void rejectsWrongCheckDigitLengthAndNonDigits() {
        assertThat(Gtin.isValid("5901234123458")).isFalse();
        assertThat(Gtin.isValid("59012341234")).isFalse();      // 11 digits
        assertThat(Gtin.isValid("59012341234A7")).isFalse();
        assertThat(Gtin.isValid("")).isFalse();
        assertThat(Gtin.isValid(null)).isFalse();
    }
}
