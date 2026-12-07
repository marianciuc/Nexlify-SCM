package com.marianciuc.nexifly.billing.settlement.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CashReportView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReportActions;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReportLine;
import org.junit.jupiter.api.Test;

/** RK layout (spec section 8) on the numbers of example 14.3. */
class CashReportPdfTest {

    static ReportLine line(String date, String number, String doc, String party, String text, String in, String out,
                           String balance, boolean cancelled) {
        return new ReportLine(UUID.randomUUID().toString(), date, number, doc, party, text, in, out, balance, cancelled);
    }

    static List<ReportLine> example() {
        return List.of(
                line("2026-12-01", "KP/K1/2026/0001", "KP", "Hurtownia Północ", "Wpłata", "1500.00", null, "2500.00", false),
                line("2026-12-01", "KW/K1/2026/0001", "KW", null, "Wpłata do banku", null, "2000.00", "500.00", false),
                line("2026-12-01", "KW/K1/2026/0002", "KW", "Jan Kowalski", "Materiały", null, "400.00", "100.00", false),
                line("2026-12-02", "KP/K1/2026/0002", "KP", "Sklep Nadmorski", "Wpłata", "250.00", null, "350.00", false));
    }

    static CashReportView report(String status, List<ReportLine> lines, String totalIn, String totalOut, String closing) {
        boolean reopened = "REOPENED".equals(status);
        return new CashReportView(UUID.randomUUID().toString(), "RK/K1/2026/001", UUID.randomUUID().toString(), "K1",
                "Kasa główna", "2026-12-01", "2026-12-02", "1000.00", totalIn, totalOut, closing, lines.size(), status,
                "2026-12-03T08:00:00Z", "ksiegowa@agro-pol.example", reopened ? "2026-12-04T08:00:00Z" : null,
                reopened ? "admin@agro-pol.example" : null, reopened ? "Brakujący dokument" : null,
                new ReportActions(false), lines);
    }

    byte[] render(CashReportView v, String name) throws Exception {
        byte[] pdf = CashReportPdf.render(v, CashDocumentPdfTest.company());
        PdfTexts.sample(name, pdf);
        return pdf;
    }

    @Test
    void example14_3Report() throws Exception {
        String t = PdfTexts.text(render(report("CLOSED", example(), "1750.00", "2400.00", "350.00"), "RK_K1_2026_001.pdf"));
        assertThat(t).contains("Raport kasowy nr RK/K1/2026/001").contains("Kasa: K1 Kasa główna")
                .contains("Okres: od 2026-12-01 do 2026-12-02").contains("Agro-Pol sp. z o.o.").contains("Przychód")
                .contains("Rozchód").contains("Nr dowodu").contains("Treść operacji")
                .contains("Sporządził: ksiegowa@agro-pol.example").contains("Zatwierdził")
                .contains("Hurtownia Północ / Wpłata").doesNotContain("OTWARTY PONOWNIE");
        assertThat(PdfTexts.has(t, "Stan poprzedni 1 000,00")).isTrue();
        assertThat(PdfTexts.has(t, "Obroty 1 750,00 2 400,00")).isTrue();
        assertThat(PdfTexts.has(t, "Stan kasy na koniec okresu 350,00")).isTrue();
        int a = t.indexOf("KP/K1/2026/0001");
        int b = t.indexOf("KW/K1/2026/0001");
        int c = t.indexOf("KW/K1/2026/0002");
        int d = t.indexOf("KP/K1/2026/0002");
        assertThat(a).isPositive();
        assertThat(a).isLessThan(b);
        assertThat(b).isLessThan(c);
        assertThat(c).isLessThan(d);
    }

    @Test
    void cancelledLineMarkedWithoutAmounts() throws Exception {
        List<ReportLine> lines = new ArrayList<>(example());
        lines.add(line("2026-12-02", "KP/K1/2026/0003", "KP", "Błąd", "Pomyłka", null, null, "350.00", true));
        String t = PdfTexts.text(render(report("CLOSED", lines, "1750.00", "2400.00", "350.00"), "RK_cancelled.pdf"));
        assertThat(t).contains("KP/K1/2026/0003").contains("anulowany");
        assertThat(PdfTexts.has(t, "Obroty 1 750,00 2 400,00")).isTrue();
        int at = t.indexOf("KP/K1/2026/0003");
        assertThat(t.substring(at, t.indexOf("anulowany", at) + 9)).doesNotContain("0,00");
    }

    @Test
    void reopenedBanner() throws Exception {
        // a document was added after the reopening: the stored closing (350,00) no longer matches the lines
        List<ReportLine> lines = new ArrayList<>(example());
        lines.add(line("2026-12-02", "KP/K1/2026/0004", "KP", "Nowy", "Dopisany", "50.00", null, "400.00", false));
        String t = PdfTexts.text(render(report("REOPENED", lines, "1750.00", "2400.00", "350.00"), "RK_reopened.pdf"));
        assertThat(t).contains("RAPORT OTWARTY PONOWNIE 2026-12-04, przyczyna: Brakujący dokument")
                .contains("RAPORT ROBOCZY");
        // totals follow the lines shown, never the stale stored snapshot
        assertThat(PdfTexts.has(t, "Obroty 1 800,00 2 400,00")).isTrue();
        assertThat(PdfTexts.has(t, "Stan kasy na koniec okresu (roboczo) 400,00")).isTrue();
        assertThat(PdfTexts.has(t, "Obroty 1 750,00")).isFalse();
        // the draft has no preparer: the e-mail of the earlier closing is not printed
        assertThat(t).contains("Sporządził").doesNotContain("ksiegowa@agro-pol.example");
        assertThat(PdfTexts.has(t, "okresu (roboczo) 350,00")).isFalse();
    }

    @Test
    void emptyPeriodAndManyLinesPaginate() throws Exception {
        String empty = PdfTexts.text(CashReportPdf.render(
                report("CLOSED", List.of(), "0.00", "0.00", "1000.00"), CashDocumentPdfTest.company()));
        assertThat(empty).contains("Brak dokumentów w okresie");
        assertThat(PdfTexts.has(empty, "Stan kasy na koniec okresu 1 000,00")).isTrue();
        List<ReportLine> many = new ArrayList<>();
        for (int i = 1; i <= 150; i++) {
            many.add(line("2026-12-01", "KP/K1/2026/%04d".formatted(i), "KP", "Kontrahent " + i, "Wpłata", "10.00", null,
                    "%d.00".formatted(1000 + i * 10), false));
        }
        byte[] pdf = CashReportPdf.render(report("CLOSED", many, "1500.00", "0.00", "2500.00"),
                CashDocumentPdfTest.company());
        assertThat(PdfTexts.pages(pdf)).isGreaterThan(1);
        assertThat(PdfTexts.text(pdf)).contains("Strona 2").contains("KP/K1/2026/0150");
    }
}
