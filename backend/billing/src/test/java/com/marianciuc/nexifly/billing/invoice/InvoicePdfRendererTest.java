package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** T-BIL-06: the PDF carries the art. 106e fields. */
class InvoicePdfRendererTest {

    @Test
    void pdfContainsMandatoryFields() throws Exception {
        Invoice inv = new Invoice();
        inv.setId(UUID.randomUUID());
        inv.setNumber("FV/2026/11/00127");
        inv.setKind(InvoiceKind.GOODS);
        inv.setStatus(InvoiceStatus.ISSUED);
        inv.setOrderNumber("ZAM/2026/11/0140");
        inv.setIssuerName("Agro-Pol sp. z o.o.");
        inv.setIssuerNip("7122903451");
        inv.setIssuerAddress("ul. Zemborzycka 112, 20-445 Lublin");
        inv.setIssuerIban("PL27114020040000300201355387");
        inv.setBuyerName("Mega-Trade S.A.");
        inv.setBuyerNip("7781405674");
        inv.setBuyerAddress("ul. Glogowska 218, 60-104 Poznan");
        inv.setIssuedAt(Instant.parse("2026-11-24T10:00:00Z"));
        inv.setSaleDate(LocalDate.parse("2026-11-26"));
        inv.setDueAt(Instant.parse("2026-11-26T10:00:00Z"));
        InvoiceLine l = new InvoiceLine();
        l.setName("Srodek czyszczacy Pro 5 l");
        l.setQuantity(new BigDecimal("80"));
        l.setUnit("szt.");
        l.setUnitPriceNet(new BigDecimal("34.50"));
        l.setVatRate(new BigDecimal("23"));
        l.setNet(new BigDecimal("2760.00"));
        l.setVat(new BigDecimal("634.80"));
        l.setGross(new BigDecimal("3394.80"));
        inv.addLine(l);
        inv.setNet(new BigDecimal("2760.00"));
        inv.setVat(new BigDecimal("634.80"));
        inv.setGross(new BigDecimal("3394.80"));

        byte[] pdf = new InvoicePdfRenderer().render(inv, null);

        assertThat(new String(pdf, 0, 5)).isEqualTo("%PDF-");
        String text = new PdfTextExtractor(new PdfReader(pdf)).getTextFromPage(1);
        assertThat(text).contains("FV/2026/11/00127", "2026-11-24", "2026-11-26", "7122903451", "7781405674",
                "Agro-Pol sp. z o.o.", "Mega-Trade S.A.", "2760.00", "634.80", "3394.80", "PL27114020040000300201355387",
                "ZAM/2026/11/0140");
    }

    @Test
    void directKindsAreRefusedWithAClearErrorInsteadOfAWrongHeading() {
        for (InvoiceKind kind : InvoiceKind.values()) {
            if (!kind.isDirect()) {
                continue;
            }
            Invoice inv = new Invoice();
            inv.setId(UUID.randomUUID());
            inv.setNumber("X/1");
            inv.setKind(kind);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> new InvoicePdfRenderer().render(inv, null))
                    .isInstanceOfSatisfying(com.marianciuc.nexifly.commons.error.ConflictException.class,
                            e -> assertThat(e.getCode()).isEqualTo("INVOICE_PDF_NOT_AVAILABLE"));
        }
    }
}
