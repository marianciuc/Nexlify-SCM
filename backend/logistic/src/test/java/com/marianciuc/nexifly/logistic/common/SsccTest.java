package com.marianciuc.nexifly.logistic.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SsccTest {

    /** Published GS1 SSCC examples (General Specifications / GS1 US): 17 data digits → check digit. */
    @ParameterizedTest
    @CsvSource({
            "10614141123456789, 7",  // (00) 1 0614141 123456789 7
            "00614141123456789, 0",  // (00) 0 0614141 123456789 0
            "37610425002123456, 9"   // (00) 3 7610425 002123456 9
    })
    void gs1Mod10CheckDigit(String data, int expected) {
        assertThat(Sscc.checkDigit(data)).isEqualTo(expected);
    }

    @Test
    void generatedSsccCarriesTheComputedCheckDigit() {
        // extension 3 + prefix 5901234 + serial 000001001 → 3590123400000100 1 + check 7
        assertThat(Sscc.of(1001)).isEqualTo("00359012340000010017");
        assertThat(Sscc.of(1002)).isEqualTo("00359012340000010024");
        for (long serial = 1000; serial < 1100; serial++) {
            String digits = Sscc.normalize(Sscc.of(serial));
            assertThat(digits).hasSize(18);
            assertThat(digits.charAt(17) - '0').isEqualTo(Sscc.checkDigit(digits.substring(0, 17)));
        }
    }

    @Test
    void seededSsccsUseTheSameCheckDigit() {
        // R__logistic_demo_seed.sql pg_temp.seed_sscc('DST/2026/11/0099', 12): serial 9 · 00099 · 012
        assertThat(Sscc.checkDigit("35901234900099012")).isEqualTo(1);
        assertThat(Sscc.checkDigit("35901234900087001")).isEqualTo(0);
    }

    @Test
    void agreesWithInventoryLabels() {
        // inventory packs with extension 0 + prefix 5901234 (inventory Sscc.of(0, "5901234", 43007)); logistic adopts
        // those 18-digit labels on ShipmentReady, so the same check digit rule must validate them
        String inventoryLabel = "059012340000043007";
        assertThat(Sscc.checkDigit(inventoryLabel.substring(0, 17))).isEqualTo(inventoryLabel.charAt(17) - '0');
        assertThat(Sscc.normalize("(00)" + inventoryLabel)).isEqualTo(inventoryLabel);
        assertThat(Sscc.normalize("00" + inventoryLabel)).isEqualTo(inventoryLabel);
    }
}
