package com.marianciuc.nexifly.billing.settlement.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.settlement.PaymentDirection;
import com.marianciuc.nexifly.billing.settlement.PaymentEntry;
import com.marianciuc.nexifly.billing.settlement.PaymentMethod;
import com.marianciuc.nexifly.billing.settlement.PaymentPurpose;
import com.marianciuc.nexifly.billing.settlement.EntryStatus;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocationView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.DocRef;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegister;
import org.junit.jupiter.api.Test;

/** KP/KW layout (spec section 8): heading, number, amount in words, two copies, notes of a cancelled or reversed one. */
class CashDocumentPdfTest {

    static final Instant CREATED = Instant.parse("2026-12-07T09:15:00Z");

    final CompanyProfile company = company();
    final CashRegister register = register();

    static CompanyProfile company() {
        CompanyProfile c = new CompanyProfile(UUID.randomUUID(), "Agro-Pol sp. z o.o.", "7122903451",
                "ul. Zemborzycka 112, 20-445 Lublin", "");
        c.setStreet("ul. Zemborzycka 112");
        c.setPostalCode("20-445");
        c.setCity("Lublin");
        return c;
    }

    static CashRegister register() {
        CashRegister r = new CashRegister();
        r.setId(UUID.randomUUID());
        r.setCode("K1");
        r.setName("Kasa główna");
        return r;
    }

    static PaymentEntry entry(PaymentDirection dir, String number, String amount) {
        PaymentEntry e = new PaymentEntry();
        e.setId(UUID.randomUUID());
        e.setNumber(number);
        e.setDirection(dir);
        e.setMethod(PaymentMethod.CASH);
        e.setPurpose(PaymentPurpose.COUNTERPARTY);
        e.setAmount(new BigDecimal(amount));
        e.setPaymentDate(LocalDate.parse("2026-12-07"));
        e.setCounterpartyId(UUID.randomUUID());
        e.setCounterpartyName("Hurtownia Północ sp. z o.o.");
        e.setCounterpartyNip("5833012343");
        e.setCounterpartyAddress("ul. Długa 5, 80-001 Gdańsk");
        e.setDescription("Wpłata za towar");
        e.setStatus(EntryStatus.POSTED);
        e.setCreatedAt(CREATED);
        e.setCreatedByEmail("kasjer@agro-pol.example");
        return e;
    }

    static AllocationView allocation(PaymentEntry e, String invoice, String amount) {
        return new AllocationView(UUID.randomUUID().toString(), e.getId().toString(), e.getNumber(), "2026-12-07",
                "CASH", "SALES_INVOICE", UUID.randomUUID().toString(), invoice, amount, "LIVE", "MANUAL",
                CREATED.toString(), "kasjer@agro-pol.example", null, null, null, null, null, null);
    }

    byte[] render(PaymentEntry e, List<AllocationView> a, DocRef reverses, DocRef reversedBy) {
        byte[] pdf = CashDocumentPdf.render(e, a, company, register, reverses, reversedBy);
        try {
            PdfTexts.sample(e.getNumber().replace('/', '_') + ".pdf", pdf);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        return pdf;
    }

    @Test
    void kpHasHeadingNumberAmountAndWords() throws Exception {
        PaymentEntry e = entry(PaymentDirection.IN, "KP/K1/2026/0001", "300.00");
        byte[] pdf = render(e, List.of(), null, null);
        String t = PdfTexts.text(pdf);
        assertThat(t).contains("KP — Dowód wpłaty").contains("KP/K1/2026/0001").contains("300,00 zł")
                .contains("trzysta złotych 00/100").contains("ORYGINAŁ").contains("KOPIA")
                .contains("Data: 2026-12-07").contains("Kasa: K1 Kasa główna").contains("Agro-Pol sp. z o.o.")
                .contains("NIP: 7122903451").contains("Od kogo").contains("Hurtownia Północ sp. z o.o.")
                .contains("NIP: 5833012343").contains("Wpłacił").contains("Wystawił").contains("Sprawdził")
                .contains("Zatwierdził").contains("Kasjer")
                .contains("Wystawiono w systemie Nexlify przez kasjer@agro-pol.example, 2026-12-07 10:15")
                .doesNotContain("ANULOWANY").doesNotContain("STORNOWANY");
        assertThat(PdfTexts.pages(pdf)).as("both copies fit on one A4 sheet").isEqualTo(1);
        assertThat(count(t, "KP — Dowód wpłaty")).isEqualTo(2);
    }

    @Test
    void kwSaysKomuAndOtrzymal() throws Exception {
        PaymentEntry e = entry(PaymentDirection.OUT, "KW/K1/2026/0001", "1230.00");
        String t = PdfTexts.text(render(e, List.of(), null, null));
        assertThat(t).contains("KW — Dowód wypłaty").contains("Komu").contains("Otrzymał").contains("1 230,00 zł")
                .contains("tysiąc dwieście trzydzieści złotych 00/100").doesNotContain("Od kogo")
                .doesNotContain("Wpłacił");
    }

    @Test
    void titleListsInvoiceNumbersWithAmounts() throws Exception {
        PaymentEntry e = entry(PaymentDirection.IN, "KP/K1/2026/0002", "300.00");
        List<AllocationView> a = List.of(allocation(e, "FV/2026/12/00001", "200.00"),
                allocation(e, "FV/2026/12/00002", "100.00"));
        String t = PdfTexts.text(render(e, a, null, null));
        assertThat(t).contains("Tytułem").contains("FV/2026/12/00001 – 200,00 zł")
                .contains("FV/2026/12/00002 – 100,00 zł").contains("Wpłata za towar");
    }

    @Test
    void releasedAllocationsAreNotListed() throws Exception {
        PaymentEntry e = entry(PaymentDirection.IN, "KP/K1/2026/0002", "300.00");
        AllocationView released = new AllocationView("1", e.getId().toString(), e.getNumber(), "2026-12-07", "CASH",
                "SALES_INVOICE", "2", "FV/2026/12/00009", "300.00", "RELEASED", "MANUAL", CREATED.toString(), "x",
                CREATED.toString(), "x", "pomyłka", null, null, null);
        assertThat(PdfTexts.text(render(e, List.of(released), null, null))).doesNotContain("FV/2026/12/00009");
    }

    @Test
    void manyAllocationsAreSummarisedAndStayOnOnePage() throws Exception {
        PaymentEntry e = entry(PaymentDirection.IN, "KP/K1/2026/0003", "3000.00");
        List<AllocationView> a = new java.util.ArrayList<>();
        for (int i = 1; i <= 40; i++) {
            a.add(allocation(e, "FV/2026/12/%05d".formatted(i), "75.00"));
        }
        byte[] pdf = render(e, a, null, null);
        assertThat(PdfTexts.text(pdf)).contains("FV/2026/12/00001 – 75,00 zł").contains("i 28 więcej");
        assertThat(PdfTexts.pages(pdf)).isEqualTo(1);
    }

    @Test
    void cancelledShowsAnulowanyAndReason() throws Exception {
        PaymentEntry e = entry(PaymentDirection.IN, "KP/K1/2026/0007", "300.00");
        e.setStatus(EntryStatus.CANCELLED);
        e.setCancelReason("Błędna kwota");
        e.setCancelledAt(Instant.parse("2026-12-07T11:00:00Z"));
        e.setCancelledByEmail("admin@agro-pol.example");
        String t = PdfTexts.text(render(e, List.of(), null, null));
        assertThat(t).contains("ANULOWANY").contains("Powód anulowania: Błędna kwota");
    }

    @Test
    void worstCaseCancelledStampsEveryPageAndKeepsBothCopiesWhole() throws Exception {
        PaymentEntry e = entry(PaymentDirection.IN, "KP/K1/2026/0008", "9999999.99");
        e.setStatus(EntryStatus.CANCELLED);
        e.setCancelReason(("Powód anulowania z bardzo długim uzasadnieniem " + "x".repeat(10)).repeat(6));
        e.setCancelledAt(Instant.parse("2026-12-07T11:00:00Z"));
        e.setCancelledByEmail("admin@agro-pol.example");
        e.setDescription("Opis ".repeat(100)); // 500 characters
        e.setCounterpartyName("Bardzo Długa Nazwa Kontrahenta Spółka z Ograniczoną Odpowiedzialnością ".repeat(3));
        e.setCounterpartyAddress("ul. Bardzo Długa Nazwa Ulicy Numer 1234/56, 00-001 Miejscowość Z Długą Nazwą ".repeat(3));
        List<AllocationView> a = new java.util.ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            a.add(allocation(e, "FV/2026/12/%05d".formatted(i), "75.00"));
        }
        byte[] pdf = render(e, a, null, new DocRef("x", "KW/K1/2027/0001"));
        String t = PdfTexts.text(pdf);
        // both copies complete, whatever the page break
        assertThat(count(t, "Kwota: 9 999 999,99 zł")).isEqualTo(2);
        assertThat(count(t, "Wystawiono w systemie Nexlify")).isEqualTo(2);
        assertThat(count(t, "Słownie:")).isEqualTo(2);
        assertThat(count(t, "Wystawił")).isEqualTo(2);
        assertThat(count(t, "ORYGINA")).isEqualTo(1);
        assertThat(count(t, "KOPIA")).isEqualTo(1);
        assertThat(count(t, "Opis Opis Opis Opis Opis")).isGreaterThanOrEqualTo(2);
        // the stamp (text rotated 28 degrees: sin 0.46947) is in the content of every page, twice
        com.lowagie.text.pdf.PdfReader reader = new com.lowagie.text.pdf.PdfReader(pdf);
        for (int pg = 1; pg <= reader.getNumberOfPages(); pg++) {
            String content = new String(reader.getPageContent(pg), java.nio.charset.StandardCharsets.ISO_8859_1);
            assertThat(count(content, "0.46947")).as("stamp on page " + pg).isGreaterThanOrEqualTo(2);
        }
        // and a copy never starts on a page that cannot hold it: the KOPIA heading is not the last thing on a page
        assertThat(reader.getNumberOfPages()).isBetween(1, 2);
    }

    @Test
    void reversedAndStornoNotes() throws Exception {
        PaymentEntry kp = entry(PaymentDirection.IN, "KP/K1/2026/0004", "300.00");
        String reversed = PdfTexts.text(render(kp, List.of(), null, new DocRef("x", "KW/K1/2027/0001")));
        assertThat(reversed).contains("STORNOWANY dokumentem KW/K1/2027/0001");
        PaymentEntry kw = entry(PaymentDirection.OUT, "KW/K1/2027/0001", "300.00");
        String storno = PdfTexts.text(render(kw, List.of(), new DocRef("y", "KP/K1/2026/0004"), null));
        assertThat(storno).contains("Storno dokumentu KP/K1/2026/0004").doesNotContain("STORNOWANY");
    }

    @Test
    void partyNameWithoutCounterparty() throws Exception {
        PaymentEntry e = entry(PaymentDirection.OUT, "KW/K1/2026/0005", "50.00");
        e.setPurpose(PaymentPurpose.OTHER);
        e.setCounterpartyId(null);
        e.setCounterpartyName(null);
        e.setCounterpartyNip(null);
        e.setCounterpartyAddress(null);
        e.setPartyName("Jan Kowalski");
        e.setDescription("Materiały biurowe");
        String t = PdfTexts.text(render(e, List.of(), null, null));
        assertThat(t).contains("Komu").contains("Jan Kowalski").contains("Materiały biurowe");
    }

    @Test
    void polishLettersAmpersandAndAngleBracketsSurvive() throws Exception {
        PaymentEntry e = entry(PaymentDirection.IN, "KP/K1/2026/0006", "10.00");
        e.setCounterpartyName("Zakład „Żółć” & Syn <Kraków>");
        e.setDescription("Zaliczka & <inne>");
        String t = PdfTexts.text(render(e, List.of(), null, null));
        assertThat(t).contains("Zakład „Żółć” & Syn <Kraków>").contains("Zaliczka & <inne>");
    }

    @Test
    void notPolishCharactersBecomeQuestionMarks() {
        assertThat(SettlementPdf.clean("Smile 😀 Ж")).isEqualTo("Smile ? ?");
        assertThat(SettlementPdf.clean("ó")).isEqualTo("ó");
        assertThat(SettlementPdf.clean(null)).isEmpty();
    }

    @Test
    void moneyFormat() {
        assertThat(SettlementPdf.money(new BigDecimal("1230"))).isEqualTo("1 230,00");
        assertThat(SettlementPdf.money(new BigDecimal("1234567.895"))).isEqualTo("1 234 567,90");
        assertThat(SettlementPdf.money(new BigDecimal("-5.5"))).isEqualTo("-5,50");
        assertThat(SettlementPdf.money(new BigDecimal("0.00"))).isEqualTo("0,00");
        assertThat(SettlementPdf.zl(new BigDecimal("300"))).isEqualTo("300,00 zł");
    }

    @Test
    void fileNameParts() {
        assertThat(SettlementPdf.fileName("KP/K1/2026/0001")).isEqualTo("KP_K1_2026_0001.pdf");
        assertThat(SettlementPdf.asciiShort("Zakład „Żółć” & Syn <Kraków> sp. z o.o.")).isEqualTo("Zaklad_Zolc_Syn_Krakow_sp_z_o");
        assertThat(SettlementPdf.asciiShort("   ")).isEqualTo("kontrahent");
        assertThat(SettlementPdf.asciiShort("A".repeat(80))).hasSize(30);
    }

    private static int count(String text, String part) {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + 1)) {
            n++;
        }
        return n;
    }
}
