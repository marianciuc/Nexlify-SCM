package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.LineView;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import org.junit.jupiter.api.Test;

/** A correction row names the original line it corrects; other lines do not. */
class LineViewTest {

    private static InvoiceLine line(UUID corrects) {
        InvoiceLine l = new InvoiceLine();
        l.setId(UUID.randomUUID());
        l.setName("A");
        l.setQuantity(new BigDecimal("2"));
        l.setUnitPriceNet(new BigDecimal("10"));
        l.setVatCode("23");
        l.setNet(new BigDecimal("20.00"));
        l.setVat(new BigDecimal("4.60"));
        l.setGross(new BigDecimal("24.60"));
        l.setCorrectsLineId(corrects);
        return l;
    }

    @Test
    void correctionRowCarriesTheCorrectedLineIdAndOtherLinesNull() {
        UUID original = UUID.randomUUID();
        LineView row = DirectInvoiceViews.line(line(original));
        assertThat(row.correctsLineId()).isEqualTo(original.toString());
        assertThat(DirectInvoiceViews.line(line(null)).correctsLineId()).isNull();
    }
}
