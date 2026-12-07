package com.marianciuc.nexifly.inventory.trade.purchase;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderPdfRenderer.PdfLine;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderPdfRenderer.PurchaseOrderPdf;

class PurchaseOrderPdfTest {

    private final PurchaseOrderPdfRenderer renderer = new PurchaseOrderPdfRenderer();

    private static PurchaseOrderPdf data(String expected, String ref, String note) {
        return data("SENT", null, null, "Hurtownia Żółć Sp. z o.o.", expected, ref, note);
    }

    private static PurchaseOrderPdf data(String status, String buyer, String buyerNip, String supplier, String expected,
                                         String ref, String note) {
        return new PurchaseOrderPdf("ZZ/2026/12/0001", status, buyer, buyerNip, "2026-12-07", expected, ref, supplier,
                "5260250995", "ul. Długa 5, 00-001 Łódź", "Magazyn Główny, ul. Składowa 1", note,
                List.of(new PdfLine("Śruba łącząca", "SKU-1", "szt.", 12, "1.25", "23", "15.00"),
                        new PdfLine("Płyta", "SKU-2", "karton", 2, "18.5000", "8", "37.00")),
                "52.00", "5.20", "57.20");
    }

    private static String text(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(pdf);
        PdfTextExtractor extractor = new PdfTextExtractor(reader);
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            sb.append(extractor.getTextFromPage(i)).append('\n');
        }
        return sb.toString();
    }

    @Test
    void startsWithPdfHeaderAndContainsNumberAndTitleAndLineTexts() throws Exception {
        byte[] pdf = renderer.render(data("2026-12-20", "ZAM-77", "Proszę o dostawę rano"));
        assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        String text = text(pdf);
        assertThat(text).contains("Zamówienie do dostawcy", "ZZ/2026/12/0001", "Hurtownia Żółć Sp. z o.o.",
                "NIP: 5260250995", "Śruba łącząca", "SKU-1", "karton", "18.5000", "37.00", "Razem brutto: 57.20",
                "Oczekiwana dostawa: 2026-12-20", "Numer u dostawcy: ZAM-77", "Proszę o dostawę rano");
    }

    @Test
    void optionalPartsAreLeftOut() throws Exception {
        String text = text(renderer.render(data(null, null, null)));
        assertThat(text).doesNotContain("Oczekiwana dostawa", "Numer u dostawcy", "Uwagi");
    }

    @Test
    void cancelledOrderIsMarkedAndSentOrderIsNot() throws Exception {
        assertThat(text(renderer.render(data("CANCELLED", null, null, "X", null, null, null)))).contains("ANULOWANE");
        assertThat(text(renderer.render(data(null, null, null)))).doesNotContain("ANULOWANE");
    }

    @Test
    void orderingCompanyIsPrintedOnlyWhenKnown() throws Exception {
        String with = text(renderer.render(data("SENT", "Kupiec Sp. z o.o.", "1234567890", "Dostawca", null, null, null)));
        assertThat(with).contains("Zamawiający", "Kupiec Sp. z o.o.", "NIP: 1234567890");
        assertThat(text(renderer.render(data("SENT", null, null, "Dostawca", null, null, null))))
                .doesNotContain("Zamawiający");
    }

    @Test
    void longOrdersSpanPagesAndNullSupplierPrintsNoNull() throws Exception {
        List<PdfLine> lines = new java.util.ArrayList<>();
        for (int i = 0; i < 200; i++) {
            lines.add(new PdfLine("Bardzo długa nazwa produktu ".repeat(6) + "X".repeat(120), "SKU-" + i, "szt.", 1,
                    "1.00", "23", "1.00"));
        }
        PurchaseOrderPdf d = new PurchaseOrderPdf("ZZ/2026/12/0002", "SENT", null, null, "2026-12-07", null, null, null,
                null, null, null, null, lines, "200.00", "46.00", "246.00");
        byte[] pdf = renderer.render(d);
        assertThat(new PdfReader(pdf).getNumberOfPages()).isGreaterThan(1);
        assertThat(text(pdf)).doesNotContain("null");
    }
}
