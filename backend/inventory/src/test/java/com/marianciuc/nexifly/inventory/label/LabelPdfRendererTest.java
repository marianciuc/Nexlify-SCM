package com.marianciuc.nexifly.inventory.label;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.marianciuc.nexifly.inventory.label.LabelPdfRenderer.Format;
import com.marianciuc.nexifly.inventory.label.LabelPdfRenderer.Label;

class LabelPdfRendererTest {

    private static final float MM = 72f / 25.4f;

    private final LabelPdfRenderer renderer = new LabelPdfRenderer();

    private static List<Label> products(int n) {
        List<Label> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(LabelPdfRenderer.product("Produkt " + i, "SKU-" + i, "szt.", "5901234123457"));
        }
        return out;
    }

    private static String text(byte[] pdf, int page) throws Exception {
        return new PdfTextExtractor(new PdfReader(pdf)).getTextFromPage(page);
    }

    @Test
    void a4SheetOf22LabelsHasTwoPages() throws Exception {
        byte[] pdf = renderer.render(Format.A4_3X7, products(22));
        PdfReader reader = new PdfReader(pdf);
        assertThat(reader.getNumberOfPages()).isEqualTo(2);
        Rectangle size = reader.getPageSize(1);
        assertThat(size.getWidth()).isCloseTo(210 * MM, org.assertj.core.data.Offset.offset(1f));
        assertThat(size.getHeight()).isCloseTo(297 * MM, org.assertj.core.data.Offset.offset(1f));
        assertThat(text(pdf, 1)).contains("Produkt 0").contains("Produkt 20").doesNotContain("Produkt 21");
        assertThat(text(pdf, 2)).contains("Produkt 21");
        assertThat(new PdfReader(renderer.render(Format.A4_3X7, products(21))).getNumberOfPages()).isEqualTo(1);
    }

    @Test
    void singleFormatHasOnePagePerLabelSized60x40() throws Exception {
        PdfReader reader = new PdfReader(renderer.render(Format.SINGLE_60X40, products(3)));
        assertThat(reader.getNumberOfPages()).isEqualTo(3);
        for (int p = 1; p <= 3; p++) {
            assertThat(reader.getPageSize(p).getWidth()).isCloseTo(60 * MM, org.assertj.core.data.Offset.offset(1f));
            assertThat(reader.getPageSize(p).getHeight()).isCloseTo(40 * MM, org.assertj.core.data.Offset.offset(1f));
        }
    }

    @Test
    void productLabelShowsNameSkuUnit() throws Exception {
        byte[] pdf = renderer.render(Format.SINGLE_60X40,
                List.of(LabelPdfRenderer.product("Mąka żytnia", "MK-1", "kg", "5901234123457")));
        // the extractor reads the CP1250 code of "ż" (0xBF) as WinAnsi "¿"; the font's own encoding is asserted below
        assertThat(text(pdf, 1)).contains("Mąka ").contains("ytnia").contains("SKU: MK-1").contains("Jedn.: kg")
                .satisfies(t -> assertThat(t.replace(" ", "")).contains("5901234123457"));
    }

    @Test
    void productWithoutGtinOrWithShortGtinCarriesCode128() throws Exception {
        Label bySku = LabelPdfRenderer.product("Łopata", "ŁP-01", "szt.", null);
        assertThat(bySku.ean()).isFalse();
        assertThat(bySku.barcode()).isEqualTo("LP-01");
        Label byGtin = LabelPdfRenderer.product("X", "SKU", "szt.", "96385074");
        assertThat(byGtin.ean()).isFalse();
        assertThat(byGtin.barcode()).isEqualTo("96385074");
        assertThat(LabelPdfRenderer.product("X", "SKU", "szt.", "5901234123457").ean()).isTrue();
        Label badCheck = LabelPdfRenderer.product("X", "SKU", "szt.", "5901234123458");
        assertThat(badCheck.ean()).isFalse();
        assertThat(badCheck.barcode()).isEqualTo("5901234123458");
        Label none = LabelPdfRenderer.product("X", "日本", "szt.", " ");
        assertThat(none.barcode()).isEmpty();
        // a label without a barcode is still printed
        assertThat(new PdfReader(renderer.render(Format.SINGLE_60X40, List.of(none))).getNumberOfPages()).isEqualTo(1);
    }

    @Test
    void locationLabelShowsRealCodeWarehouseZone() throws Exception {
        Label l = LabelPdfRenderer.location("PRZYJĘCIA", "MAG1 Magazyn główny", "A Strefa");
        assertThat(l.barcode()).isEqualTo("PRZYJECIA");
        String t = text(renderer.render(Format.A4_3X7, List.of(l)), 1);
        assertThat(t).contains("PRZYJĘCIA").contains("Magazyn: MAG1 Magazyn główny").contains("Strefa: A Strefa");
    }

    @Test
    void batchLabelShowsExpiry() throws Exception {
        Label l = LabelPdfRenderer.batch("B-77", "Mleko", "MAG1", "2027-03-01", "A-01");
        String t = text(renderer.render(Format.SINGLE_60X40, List.of(l)), 1);
        assertThat(t).contains("Partia B-77").contains("Mleko").contains("ne do: 2027-03-01").contains("A-01");
        assertThat(new String(renderer.render(Format.SINGLE_60X40, List.of(l)), java.nio.charset.StandardCharsets.ISO_8859_1))
                .contains("/zdotaccent");
        assertThat(text(renderer.render(Format.SINGLE_60X40,
                List.of(LabelPdfRenderer.batch("B-1", "Mleko", "MAG1", null, ""))), 1)).contains("ne do: -");
    }

    @Test
    void longNameIsTruncatedNotOverflowing() throws Exception {
        String name = "Bardzo długa nazwa produktu ".repeat(8).trim();
        assertThat(name.length()).isGreaterThan(200);
        List<Label> labels = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            labels.add(LabelPdfRenderer.product(name, "S" + i, "szt.", "5901234123457"));
        }
        byte[] pdf = renderer.render(Format.A4_3X7, labels);
        assertThat(new PdfReader(pdf).getNumberOfPages()).isEqualTo(1);
        String t = text(pdf, 1);
        assertThat(t).contains("...").doesNotContain(name);
        assertThat(new PdfReader(renderer.render(Format.SINGLE_60X40, labels.subList(0, 4))).getNumberOfPages())
                .isEqualTo(4);
        // fit() really measures: the cut text is no wider than the cell's inner width
        com.lowagie.text.pdf.BaseFont f;
        try {
            f = com.lowagie.text.pdf.BaseFont.createFont(com.lowagie.text.pdf.BaseFont.HELVETICA_BOLD,
                    com.lowagie.text.pdf.BaseFont.CP1250, com.lowagie.text.pdf.BaseFont.NOT_EMBEDDED);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        float inner = 60 * MM - 12;
        assertThat(f.getWidthPoint(LabelPdfRenderer.fit(f, 10f, name, inner), 10f)).isLessThanOrEqualTo(inner);
        assertThat(LabelPdfRenderer.fit(f, 10f, "Krótka", inner)).isEqualTo("Krótka");
        assertThat(LabelPdfRenderer.fit(f, 10f, null, inner)).isEmpty();
    }

    @Test
    void longCode128DrawsNoBarsButPrintsTheCodeAsText() throws Exception {
        String code = "ABCDEFGHIJ".repeat(6) + "KLMN";
        assertThat(code).hasSize(64);
        Label l = LabelPdfRenderer.location(code, "M", "Z");
        assertThat(renderer.barcodeModule(l, Format.SINGLE_60X40)).isZero();
        byte[] pdf = renderer.render(Format.SINGLE_60X40, List.of(l));
        assertThat(new PdfReader(pdf).getNumberOfPages()).isEqualTo(1);
        assertThat(forms(pdf)).isZero();
        assertThat(text(pdf, 1)).contains("ABCDEFGHIJ");
    }

    @Test
    void shortCode128IsDrawnWithModuleOfAtLeast025Mm() throws Exception {
        Label l = LabelPdfRenderer.location("A-01-02", "M", "Z");
        assertThat(renderer.barcodeModule(l, Format.SINGLE_60X40)).isGreaterThanOrEqualTo(0.25f * MM - 0.001f);
        byte[] pdf = renderer.render(Format.SINGLE_60X40, List.of(l));
        assertThat(forms(pdf)).isEqualTo(1);
        assertThat(text(pdf, 1)).contains("A-01-02");
    }

    @Test
    void nameOfTwoLongWordsWrapsAndKeepsBothWords() throws Exception {
        Label l = LabelPdfRenderer.product("Detergentkoncentrat Superuniwersalny", "S1", "szt.", null);
        byte[] pdf = renderer.render(Format.SINGLE_60X40, List.of(l));
        String t = text(pdf, 1);
        assertThat(t).contains("Detergentkoncentrat").contains("Superuniwersalny").doesNotContain("...");
        assertThat(new PdfReader(pdf).getNumberOfPages()).isEqualTo(1);
    }

    @Test
    void a4CellsHaveNoGuideRectangle() throws Exception {
        byte[] pdf = renderer.render(Format.A4_3X7, products(3));
        assertThat(new String(new PdfReader(pdf).getPageContent(1),
                java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain(" re\n").doesNotContain(" re ");
    }

    private static int forms(byte[] pdf) {
        String raw = new String(pdf, java.nio.charset.StandardCharsets.ISO_8859_1);
        return (int) java.util.regex.Pattern.compile("/Subtype\\s*/Form").matcher(raw).results().count();
    }

    @Test
    void noLabelsIsRejected() {
        assertThatThrownBy(() -> renderer.render(Format.A4_3X7, List.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
