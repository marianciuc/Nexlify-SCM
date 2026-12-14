package com.marianciuc.nexifly.billing.settlement.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CounterpartyCard;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.OpenItemView;
import com.marianciuc.nexifly.billing.settlement.pdf.DunningLetterPdf.DunningLetter;
import org.junit.jupiter.api.Test;

/** Wezwanie do zapłaty (spec section 8). */
class DunningLetterPdfTest {

    static OpenItemView item(String number, String issue, String due, String open, int days) {
        return new OpenItemView("RECEIVABLE", "SALES_INVOICE", UUID.randomUUID().toString(), number, "DIRECT", "VAT",
                UUID.randomUUID().toString(), "Hurtownia Bałtyk", issue, due, open, "0.00", open, "UNPAID", days,
                "1_30", null, false);
    }

    static DunningLetter letter(String iban) {
        CompanyProfile c = CashDocumentPdfTest.company();
        CounterpartyCard debtor = new CounterpartyCard(UUID.randomUUID().toString(), "Hurtownia Bałtyk sp. z o.o.",
                "5833012343", "ul. Długa 5", "80-001", "Gdańsk", "PL");
        return new DunningLetter(c, debtor, LocalDate.parse("2026-12-07"), "Lublin", 7, LocalDate.parse("2026-12-14"),
                iban, List.of(item("FV/2026/11/00007", "2026-11-01", "2026-11-15", "615.00", 22),
                item("FV/2026/11/00009", "2026-11-10", "2026-11-24", "1000.50", 13)), new BigDecimal("1615.50"));
    }

    String text(DunningLetter l) throws Exception {
        byte[] pdf = DunningLetterPdf.render(l);
        PdfTexts.sample("Wezwanie_" + (l.iban() == null ? "noiban" : "iban") + ".pdf", pdf);
        assertThat(PdfTexts.pages(pdf)).isEqualTo(1);
        return PdfTexts.text(pdf);
    }

    @Test
    void listsOverdueItemsTotalDeadlineAndIban() throws Exception {
        String t = text(letter("PL61109010140000071219812874"));
        for (String head : new String[] {"Nr faktury", "Data wystawienia", "Termin płatności", "Dni po terminie"}) {
            assertThat(PdfTexts.has(t, head)).as(head).isTrue();
        }
        assertThat(t).contains("WEZWANIE DO ZAPŁATY").contains("Lublin, 2026-12-07").contains("Agro-Pol sp. z o.o.")
                .contains("NIP: 7122903451").contains("Hurtownia Bałtyk sp. z o.o.").contains("NIP: 5833012343")
                .contains("ul. Długa 5").contains("80-001 Gdańsk")
                .contains("Wzywamy do zapłaty kwoty 1 615,50 zł w terminie 7 dni od otrzymania wezwania, tj. do"
                        + " 2026-12-14, na rachunek PL61109010140000071219812874")
                .contains("Kwota do zapłaty").contains("FV/2026/11/00007 2026-11-01 2026-11-15 22 615,00")
                .contains("FV/2026/11/00009 2026-11-10 2026-11-24 13 1 000,50")
                .contains("Razem 1 615,50 zł");
    }

    @Test
    void withoutIbanSaysAccountOnInvoice() throws Exception {
        for (String blank : new String[] {null, "", "  "}) {
            assertThat(text(letter(blank))).contains("na rachunek wskazany na fakturze");
        }
    }

    @Test
    void interestClauseWithoutAmount() throws Exception {
        String t = text(letter(null));
        assertThat(t).contains("Zastrzegamy sobie prawo do naliczenia odsetek ustawowych za opóźnienie w transakcjach"
                + " handlowych").doesNotContain("odsetki w wysokości").doesNotContain("Odsetki:");
    }

    @Test
    void noPlaceStillPrintsDate() throws Exception {
        DunningLetter l = letter(null);
        DunningLetter noPlace = new DunningLetter(l.creditor(), l.debtor(), l.date(), null, l.deadlineDays(),
                l.deadline(), null, l.items(), l.total());
        assertThat(text(noPlace)).contains("2026-12-07").doesNotContain("null");
    }
}
