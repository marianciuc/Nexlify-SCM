package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.inventory.documents.LayerValuation.Layer;
import com.marianciuc.nexifly.inventory.documents.LayerValuation.Move;
import com.marianciuc.nexifly.inventory.documents.StockDocumentPdfRenderer.PdfCost;
import com.marianciuc.nexifly.inventory.documents.StockDocumentPdfRenderer.PdfDocument;
import com.marianciuc.nexifly.inventory.documents.StockDocumentPdfRenderer.PdfLine;

/** Pure parts of the valuation / trace / PDF code (vault note 34 §6, §8, §4). */
class LedgerUnitTest {

    static final Instant T0 = Instant.parse("2026-12-01T08:00:00Z");

    static Move move(int hours, int qty, int balance, String cost) {
        return new Move(T0.plusSeconds(hours * 3600L), qty, balance, new BigDecimal(cost));
    }

    @Test
    @DisplayName("Layer at a date: receipt, partial issue, PZK revaluation, later movements ignored")
    void layerReplay() {
        List<Move> card = List.of(
                move(0, 2000, 2000, "14.0000"),
                move(2, -120, 1880, "14.0000"),
                move(4, 0, 1880, "14.8000"),     // PZK: cost only
                move(6, -80, 1800, "14.8000"));
        assertThat(LayerValuation.at(card, T0.minusSeconds(1), T0, 1800, new BigDecimal("14.8")).quantity()).isZero();
        Layer afterIssue = LayerValuation.at(card, T0.plusSeconds(3 * 3600), T0, 1800, new BigDecimal("14.8"));
        assertThat(afterIssue.quantity()).isEqualTo(1880);
        assertThat(afterIssue.unitCost()).isEqualByComparingTo("14.0000");
        assertThat(afterIssue.value()).isEqualByComparingTo("26320.00");
        Layer afterPzk = LayerValuation.at(card, T0.plusSeconds(5 * 3600), T0, 1800, new BigDecimal("14.8"));
        assertThat(afterPzk.unitCost()).isEqualByComparingTo("14.8000");
        Layer end = LayerValuation.at(card, T0.plusSeconds(10 * 3600), T0, 1800, new BigDecimal("14.8"));
        assertThat(end.quantity()).isEqualTo(1800);
        assertThat(end.value()).isEqualByComparingTo("26640.00");
    }

    @Test
    @DisplayName("Receipt into a non-empty batch re-averages the layer like StockLedger.receive (note 34 §6 example)")
    void weightedMerge() {
        List<Move> card = List.of(move(0, 500, 500, "14.20"), move(1, 2000, 2500, "14.80"));
        Layer l = LayerValuation.at(card, T0.plusSeconds(7200), T0, 2500, BigDecimal.ZERO);
        assertThat(l.quantity()).isEqualTo(2500);
        assertThat(l.unitCost()).isEqualByComparingTo("14.6800");
        assertThat(l.value()).isEqualByComparingTo("36700.00");
    }

    @Test
    @DisplayName("Empty card (seeded stock): current quantity once received, nothing before")
    void emptyCard() {
        assertThat(LayerValuation.at(List.of(), T0, T0.minusSeconds(60), 40, new BigDecimal("2.5")).quantity()).isEqualTo(40);
        assertThat(LayerValuation.at(List.of(), T0, T0.plusSeconds(60), 40, new BigDecimal("2.5")).quantity()).isZero();
        assertThat(LayerValuation.at(List.of(), T0, null, 7, null).unitCost()).isEqualByComparingTo("0");
    }

    @Test
    void valuationDateParsing() {
        Instant now = Instant.parse("2026-12-10T10:00:00Z");
        assertThat(ValuationService.instant(null, now)).isEqualTo(now);
        assertThat(ValuationService.instant(" ", now)).isEqualTo(now);
        // end of 2026-12-01 in Europe/Warsaw (UTC+1)
        assertThat(ValuationService.instant("2026-12-01", now)).isEqualTo(Instant.parse("2026-12-01T22:59:59.999999999Z"));
        assertThat(ValuationService.instant("2026-12-01T12:00:00Z", now)).isEqualTo(Instant.parse("2026-12-01T12:00:00Z"));
        assertThatThrownBy(() -> ValuationService.instant("1.12.2026", now)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void traceDirectionAndPrefix() {
        assertThat(TraceService.direction(null)).isTrue();
        assertThat(TraceService.direction("forward")).isTrue();
        assertThat(TraceService.direction("BACKWARD")).isFalse();
        assertThatThrownBy(() -> TraceService.direction("UP")).isInstanceOf(BadRequestException.class);
        assertThat(TraceService.prefix("PZ/SZC1/2026/12/0007")).isEqualTo("PZ");
        assertThat(TraceService.prefix("legacy")).isNull();
    }

    static PdfDocument doc(String status, boolean showCost) {
        return new PdfDocument("PZ/SZC1/2026/12/0007", "PZ", status, "2026-12-01", "SZC1 · Magazyn Szczecin",
                "ul. Portowa 1, Szczecin", null, "Stretch-Pol sp. z o.o.", "FV 12/2026", null, null, null, "user-1",
                "2026-12-01T09:00:00Z", "user-2",
                List.of(new PdfLine("Klej do płytek C1T 25 kg", "5901234123457", "L-2412-A", "2027-12-31", 2000, "szt.",
                                "14.80", "29600.00"),
                        new PdfLine("Fuga cementowa 5 kg", null, "L-2412-B", null, 1000, "szt.", "8.72", "8717.00")),
                List.of(new PdfCost("TRANSPORT", "Fracht", "1100.00", "weight")), "38317.00", showCost);
    }

    static String text(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(pdf);
        try {
            StringBuilder out = new StringBuilder();
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            for (int i = 1; i <= reader.getNumberOfPages(); i++) {
                out.append(extractor.getTextFromPage(i));
            }
            return out.toString();
        } finally {
            reader.close();
        }
    }

    @Test
    @DisplayName("PDF of a PZ: number, Polish diacritics, lines; cost columns only with the cost right (T-WMS-08)")
    void pdf() throws Exception {
        StockDocumentPdfRenderer renderer = new StockDocumentPdfRenderer();
        byte[] withCost = renderer.render(doc("POSTED", true));
        assertThat(new String(withCost, 0, 5, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        String t = text(withCost);
        assertThat(t).contains("PZ/SZC1/2026/12/0007", "Przyjęcie zewnętrzne", "Klej do płytek", "L-2412-A",
                "Koszt jedn.", "29600.00", "Fracht", "38317.00");
        String noCost = text(renderer.render(doc("POSTED", false)));
        assertThat(noCost).contains("L-2412-B").doesNotContain("Koszt jedn.", "29600.00", "Fracht", "38317.00");
        String draft = text(renderer.render(doc("DRAFT", false)));
        assertThat(draft).contains("SZKIC");
        assertThat(StockDocumentPdfRenderer.status("CANCELLED")).contains("STORNO");
    }
}
