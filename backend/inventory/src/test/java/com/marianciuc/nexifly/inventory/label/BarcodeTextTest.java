package com.marianciuc.nexifly.inventory.label;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BarcodeTextTest {

    @Test
    void code128FoldsPolishLettersAndKeepsAscii() {
        assertThat(BarcodeText.code128("PRZYJĘCIA")).isEqualTo("PRZYJECIA");
        assertThat(BarcodeText.code128("ŁA-01")).isEqualTo("LA-01");
        assertThat(BarcodeText.code128("zażółć gęślą")).isEqualTo("zazolc gesla");
        assertThat(BarcodeText.code128("A-01-02")).isEqualTo("A-01-02");
    }

    @Test
    void code128DropsWhatIsNotPrintableAscii() {
        assertThat(BarcodeText.code128("A\tB\u0001C€D")).isEqualTo("ABCD");
        assertThat(BarcodeText.code128("日本")).isEmpty();
        assertThat(BarcodeText.code128(null)).isEmpty();
    }

    @Test
    void ean13AcceptsTwelveAndThirteenDigitsOnly() {
        assertThat(BarcodeText.ean13("5901234123457")).isEqualTo("5901234123457");
        assertThat(BarcodeText.ean13("012345678905")).isEqualTo("0012345678905");
        assertThat(BarcodeText.ean13("96385074")).isEmpty();
        assertThat(BarcodeText.ean13("5901234123458")).isEmpty();
        assertThat(BarcodeText.ean13("012345678906")).isEmpty();
        assertThat(BarcodeText.ean13("590123412345X")).isEmpty();
        assertThat(BarcodeText.ean13(null)).isEmpty();
    }
}
