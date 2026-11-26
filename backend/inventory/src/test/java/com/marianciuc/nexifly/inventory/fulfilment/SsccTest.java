package com.marianciuc.nexifly.inventory.fulfilment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SsccTest {

    @Test
    void gs1ReferenceExample() {
        // GS1 General Specifications example: (00) 1 0614141 123456789 7
        assertThat(Sscc.checkDigit("10614141123456789")).isEqualTo(7);
        assertThat(Sscc.of(1, "0614141", 123456789L)).isEqualTo("106141411234567897");
    }

    @ParameterizedTest
    @CsvSource({"4101, 059012340000041010", "4102, 059012340000041027"})
    void generatesEighteenDigitsWithCheckDigit(long serial, String expected) {
        String sscc = Sscc.of(0, Sscc.COMPANY_PREFIX, serial);
        assertThat(sscc).hasSize(18).isEqualTo(expected);
        assertThat(Sscc.isValid(sscc)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"376104250021234569", "006141411234567890", "00590771200000042124", "00590771200000099999",
            "00590771200000042131"})
    void acceptsPublishedAndSeededSsccs(String sscc) {
        // GS1 US example, GS1 General Specifications example, V909 corrected dock units (20 digits incl. AI 00)
        assertThat(Sscc.isValid(sscc)).isTrue();
    }

    @Test
    void detectsWrongCheckDigit() {
        assertThat(Sscc.isValid("00590771200000042127")).isFalse(); // pre-V909 seed value
        assertThat(Sscc.isValid("106141411234567890")).isFalse();
    }

    @Test
    void normalizesScannerInput() {
        assertThat(Sscc.normalize("(00)106141411234567897")).isEqualTo("106141411234567897");
        assertThat(Sscc.normalize("00106141411234567897")).isEqualTo("106141411234567897");
        assertThat(Sscc.normalize(" 1061 4141 1234 5678 97 ")).isEqualTo("106141411234567897");
        assertThat(Sscc.humanReadable("106141411234567897")).isEqualTo("(00)106141411234567897");
    }

    @Test
    void rejectsSerialThatDoesNotFit() {
        assertThatThrownBy(() -> Sscc.of(0, Sscc.COMPANY_PREFIX, 1_000_000_000L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Sscc.checkDigit("12a")).isInstanceOf(IllegalArgumentException.class);
    }
}
