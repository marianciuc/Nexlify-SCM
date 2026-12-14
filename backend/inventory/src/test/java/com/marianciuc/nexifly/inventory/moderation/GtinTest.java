package com.marianciuc.nexifly.inventory.moderation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** T-CAT-01: GS1 mod-10 check digit for GTIN-8/12/13/14. */
class GtinTest {

    @ParameterizedTest
    @ValueSource(strings = {"96385074", "036000291452", "5907712000425", "5901234123457", "10012345000017",
            "590 7712 000425"})
    void acceptsValidCodes(String code) {
        assertThat(Gtin.isValid(code)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"5901234567029", "5907712000426", "123", "59077120004251", "590771200042A", ""})
    void rejectsInvalidCodes(String code) {
        assertThat(Gtin.isValid(code)).isFalse();
    }

    @Test
    void nullIsInvalid() {
        assertThat(Gtin.isValid(null)).isFalse();
        assertThat(Gtin.normalize(null)).isEmpty();
    }

    @Test
    void computesCheckDigit() {
        assertThat(Gtin.checkDigit("590771200042")).isEqualTo(5);
        assertThat(Gtin.checkDigit("9638507")).isEqualTo(4);
    }
}
