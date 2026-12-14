package com.marianciuc.nexifly.billing.invoice;

import java.time.YearMonth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InvoiceKindTest {

    @Test
    void seriesOfNewKinds() {
        assertThat(InvoiceKind.PROFORMA.series()).isEqualTo("PRO");
        assertThat(InvoiceKind.ADVANCE.series()).isEqualTo("FZ");
        assertThat(InvoiceKind.DIRECT.series()).isEqualTo("FV");
        assertThat(InvoiceKind.DIRECT_CORRECTION.series()).isEqualTo("FK");
    }

    @Test
    void numberFormats() {
        YearMonth december = YearMonth.of(2026, 12);
        assertThat(DocumentNumbers.format("PRO", december, 1)).isEqualTo("PRO/2026/12/0001");
        assertThat(DocumentNumbers.format("FZ", december, 1)).isEqualTo("FZ/2026/12/0001");
        assertThat(DocumentNumbers.format("FV", december, 1)).isEqualTo("FV/2026/12/00001");
    }

    @Test
    void onlyTheFourNewKindsAreDirect() {
        for (InvoiceKind kind : InvoiceKind.values()) {
            boolean expected = kind == InvoiceKind.PROFORMA || kind == InvoiceKind.ADVANCE
                    || kind == InvoiceKind.DIRECT || kind == InvoiceKind.DIRECT_CORRECTION;
            assertThat(kind.isDirect()).as(kind.name()).isEqualTo(expected);
        }
    }
}
