package com.marianciuc.nexifly.billing.ksef.fa3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;


import com.marianciuc.nexifly.billing.ksef.TestNips;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.AdvanceRef;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Correction;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Exemption;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Line;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.OrderLine;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.OrderValue;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Party;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Payment;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.RateTotal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.w3c.dom.Document;

/** Every document {@link Fa3Builder} produces validates against the bundled XSD ({@link Fa3Schema}). */
class Fa3BuilderTest {

        static final Instant NOW = Instant.parse("2026-12-07T09:15:30.123456Z");
    static final LocalDate ISSUE = LocalDate.of(2026, 12, 7);
    static final String SELLER_NIP = TestNips.random();
    static final String BUYER_NIP = TestNips.random();

    final Fa3Builder builder = new Fa3Builder(Clock.fixed(NOW, ZoneOffset.UTC));

    // ------------------------------------------------------------------------------------------ VAT

    @Test
    void vatInvoiceMatchesSampleFields() throws Exception {
        Fa3Invoice inv = vat(ISSUE.minusDays(2), null, buyer(BUYER_NIP), new Payment("PRZELEW", ISSUE.plusDays(14), null),
                false, null);

        Document doc = valid(inv);

        assertThat(text(doc, "/f:Faktura/f:Naglowek/f:DataWytworzeniaFa")).isEqualTo("2026-12-07T09:15:30Z");
        assertThat(text(doc, "//f:Fa/f:P_2")).isEqualTo("FV/2026/12/00001");
        assertThat(text(doc, "//f:Fa/f:P_1")).isEqualTo("2026-12-07");
        assertThat(text(doc, "//f:Fa/f:P_6")).isEqualTo("2026-12-05");
        assertThat(text(doc, "//f:Fa/f:P_13_1")).isEqualTo("1000.00");
        assertThat(text(doc, "//f:Fa/f:P_14_1")).isEqualTo("230.00");
        assertThat(text(doc, "//f:Fa/f:P_13_2")).isEqualTo("100.00");
        assertThat(text(doc, "//f:Fa/f:P_14_2")).isEqualTo("8.00");
        assertThat(text(doc, "//f:Fa/f:P_15")).isEqualTo("1338.00");
        assertThat(text(doc, "//f:Fa/f:RodzajFaktury")).isEqualTo("VAT");
        assertThat(text(doc, "//f:Podmiot1/f:DaneIdentyfikacyjne/f:NIP")).isEqualTo(SELLER_NIP);
        assertThat(text(doc, "//f:Podmiot2/f:DaneIdentyfikacyjne/f:NIP")).isEqualTo(BUYER_NIP);
        assertThat(text(doc, "//f:Podmiot2/f:JST")).isEqualTo("2");
        assertThat(text(doc, "//f:Fa/f:FaWiersz[1]/f:P_8B")).isEqualTo("10");
        assertThat(text(doc, "//f:Fa/f:FaWiersz[1]/f:P_9A")).isEqualTo("100.00");
        assertThat(text(doc, "//f:Fa/f:FaWiersz[2]/f:P_12")).isEqualTo("8");
        assertThat(count(doc, "//f:Fa/f:Adnotacje/f:Zwolnienie/f:P_19N")).isEqualTo(1);
        // the sample has no P_6 (its sale date is the issue date); everything else is the same element set
        Set<String> expected = new TreeSet<>(elements(parse(sample("vat.xml"))));
        expected.add("P_6");
        assertThat(elements(doc)).isEqualTo(expected);
    }

    @Test
    void saleDateEqualToIssueDateWritesNoP6() throws Exception {
        Document doc = valid(vat(ISSUE, null, buyer(BUYER_NIP), new Payment("PRZELEW", ISSUE, null), false, null));

        assertThat(count(doc, "//f:Fa/f:P_6")).isZero();
        assertThat(count(doc, "//f:Fa/f:OkresFa")).isZero();
        assertThat(elements(doc)).isEqualTo(elements(parse(sample("vat.xml"))));
    }

    @Test
    void buyerWithoutNipUsesBrakId() throws Exception {
        Document doc = valid(vat(ISSUE, null, new Party(null, "Jan Testowy", "ul. Próbna 3", "80-001 Gdańsk", "PL"),
                new Payment("GOTOWKA", null, null), false, null));

        assertThat(text(doc, "//f:Podmiot2/f:DaneIdentyfikacyjne/f:BrakID")).isEqualTo("1");
        assertThat(count(doc, "//f:Podmiot2/f:DaneIdentyfikacyjne/f:NIP")).isZero();
        assertThat(text(doc, "//f:Podmiot2/f:DaneIdentyfikacyjne/f:Nazwa")).isEqualTo("Jan Testowy");
        assertThat(text(doc, "//f:Fa/f:Platnosc/f:FormaPlatnosci")).isEqualTo("1");
    }

    @Test
    void buyerWithoutAddressOmitsAdresAndBlankNameOmitsNazwa() throws Exception {
        Document doc = valid(vat(ISSUE, null, new Party(null, "  ", null, null, null), new Payment("KARTA", null, null),
                false, null));

        assertThat(count(doc, "//f:Podmiot2/f:Adres")).isZero();
        assertThat(count(doc, "//f:Podmiot2/f:DaneIdentyfikacyjne/f:Nazwa")).isZero();
        assertThat(text(doc, "//f:Fa/f:Platnosc/f:FormaPlatnosci")).isEqualTo("2");
    }

    @Test
    void buyerWithCityButNoStreetPutsTheCityIntoTheFirstLine() throws Exception {
        Document doc = valid(vat(ISSUE, null, new Party(BUYER_NIP, "Kupiec", null, "30-001 Kraków", null),
                new Payment("PRZELEW", null, null), false, null));

        assertThat(text(doc, "//f:Podmiot2/f:Adres/f:AdresL1")).isEqualTo("30-001 Kraków");
        assertThat(count(doc, "//f:Podmiot2/f:Adres/f:AdresL2")).isZero();
        assertThat(text(doc, "//f:Podmiot2/f:Adres/f:KodKraju")).isEqualTo("PL");
    }

    @Test
    void periodSaleDateUsesOkresFa() throws Exception {
        Document doc = valid(vat(ISSUE.minusDays(1), ISSUE.minusDays(6), buyer(BUYER_NIP),
                new Payment("PRZELEW", null, null), false, null));

        assertThat(count(doc, "//f:Fa/f:P_6")).isZero();
        assertThat(text(doc, "//f:Fa/f:OkresFa/f:P_6_Od")).isEqualTo("2026-12-01");
        assertThat(text(doc, "//f:Fa/f:OkresFa/f:P_6_Do")).isEqualTo("2026-12-06");
    }

    @Test
    void zwLineCarriesExemptionBasis() throws Exception {
        Fa3Invoice inv = new Fa3Invoice("VAT", "FV/2026/12/00002", ISSUE, ISSUE, null, seller(), buyer(BUYER_NIP),
                List.of(new Line(1, "Usługa zwolniona", "usł.", BigDecimal.ONE, new BigDecimal("30.0000"),
                        new BigDecimal("30.00"), "ZW", false)),
                List.of(new RateTotal("ZW", new BigDecimal("30.00"), BigDecimal.ZERO)), new BigDecimal("30.00"),
                new Payment("PRZELEW", null, null), false,
                new Exemption("USTAWA", "art. 43 ust. 1 pkt 18 ustawy o VAT"), null, List.of(), null, null);

        Document doc = valid(inv);

        assertThat(text(doc, "//f:Adnotacje/f:Zwolnienie/f:P_19")).isEqualTo("1");
        assertThat(text(doc, "//f:Adnotacje/f:Zwolnienie/f:P_19A")).isEqualTo("art. 43 ust. 1 pkt 18 ustawy o VAT");
        assertThat(count(doc, "//f:Adnotacje/f:Zwolnienie/f:P_19N")).isZero();
        assertThat(text(doc, "//f:FaWiersz/f:P_12")).isEqualTo("zw");
        assertThat(text(doc, "//f:Fa/f:P_13_7")).isEqualTo("30.00");
        assertThat(count(doc, "//f:Fa/f:P_14_1")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"DYREKTYWA, P_19B", "INNA, P_19C"})
    void otherExemptionKindsUseTheirField(String kind, String field) throws Exception {
        Fa3Invoice inv = new Fa3Invoice("VAT", "FV/2026/12/00002", ISSUE, ISSUE, null, seller(), buyer(BUYER_NIP),
                List.of(new Line(1, "Usługa", "usł.", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN, "ZW", false)),
                List.of(new RateTotal("ZW", BigDecimal.TEN, BigDecimal.ZERO)), BigDecimal.TEN,
                new Payment("PRZELEW", null, null), false, new Exemption(kind, "Podstawa"), null, List.of(), null, null);

        assertThat(text(valid(inv), "//f:Adnotacje/f:Zwolnienie/f:" + field)).isEqualTo("Podstawa");
    }

    @Test
    void splitPaymentSetsP18A() throws Exception {
        Document on = valid(vat(ISSUE, null, buyer(BUYER_NIP), new Payment("PRZELEW", null, null), true, null));
        Document off = valid(vat(ISSUE, null, buyer(BUYER_NIP), new Payment("PRZELEW", null, null), false, null));

        assertThat(text(on, "//f:Adnotacje/f:P_18A")).isEqualTo("1");
        assertThat(text(off, "//f:Adnotacje/f:P_18A")).isEqualTo("2");
    }

    @Test
    void paymentBlockHasDueDateFormAndAccount() throws Exception {
        Document doc = valid(vat(ISSUE, null, buyer(BUYER_NIP),
                new Payment("PRZELEW", ISSUE.plusDays(14), "PL27 1140 2004 0000 3002 0135 5387"), false, null));

        assertThat(text(doc, "//f:Platnosc/f:TerminPlatnosci/f:Termin")).isEqualTo("2026-12-21");
        assertThat(text(doc, "//f:Platnosc/f:FormaPlatnosci")).isEqualTo("6");
        assertThat(text(doc, "//f:Platnosc/f:RachunekBankowy/f:NrRB")).isEqualTo("PL27114020040000300201355387");
        assertThat(count(doc, "//f:Platnosc/f:Zaplacono")).isZero();
    }

    @Test
    void cashPaymentCarriesNoBankAccount() throws Exception {
        Document doc = valid(vat(ISSUE, null, buyer(BUYER_NIP),
                new Payment("GOTOWKA", null, "PL27114020040000300201355387"), false, null));

        assertThat(count(doc, "//f:Platnosc/f:RachunekBankowy")).isZero();
        assertThat(count(doc, "//f:Platnosc/f:TerminPlatnosci")).isZero();
    }

    @ParameterizedTest
    @CsvSource({
            "23, 23, P_13_1, P_14_1",
            "8, 8, P_13_2, P_14_2",
            "5, 5, P_13_3, P_14_3",
            "0, 0 KR, P_13_6_1, ",
            "ZW, zw, P_13_7, ",
            "NP, np I, P_13_8, "})
    void everyVatCodeMapsAsInFindings(String code, String p12, String p13, String p14) throws Exception {
        assertThat(Fa3Codes.p12(code)).isEqualTo(p12);
        assertThat(Fa3Codes.p13Field(code)).isEqualTo(p13);
        assertThat(Fa3Codes.p14Field(code)).isEqualTo(p14);
        BigDecimal vat = p14 == null ? BigDecimal.ZERO : new BigDecimal("10.00").multiply(new BigDecimal(code))
                .divide(new BigDecimal("100"));
        Fa3Invoice inv = new Fa3Invoice("VAT", "FV/2026/12/00003", ISSUE, ISSUE, null, seller(), buyer(BUYER_NIP),
                List.of(new Line(1, "Towar", "szt.", BigDecimal.ONE, BigDecimal.TEN, new BigDecimal("10.00"), code, false)),
                List.of(new RateTotal(code, new BigDecimal("10.00"), vat)), new BigDecimal("10.00").add(vat),
                new Payment("PRZELEW", null, null), false,
                "ZW".equals(code) ? new Exemption("USTAWA", "art. 43") : null, null, List.of(), null, null);

        Document doc = valid(inv);

        assertThat(text(doc, "//f:FaWiersz/f:P_12")).isEqualTo(p12);
        assertThat(text(doc, "//f:Fa/f:" + p13)).isEqualTo("10.00");
        if (p14 != null) {
            assertThat(text(doc, "//f:Fa/f:" + p14)).isEqualTo(vat.setScale(2).toPlainString());
        }
    }

    @Test
    void codesOutsideTheTablesAreRefused() {
        assertThatThrownBy(() -> Fa3Codes.p12("7")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Fa3Codes.p13Field(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Fa3Codes.formaPlatnosci("BLIK")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Fa3Codes.formaPlatnosci(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Fa3Codes.p19Field("X")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Fa3Codes.p19Field(null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(Fa3Codes.formaPlatnosci("PRZELEW")).isEqualTo("6");
        assertThat(Fa3Codes.formaPlatnosci("GOTOWKA")).isEqualTo("1");
        assertThat(Fa3Codes.formaPlatnosci("KARTA")).isEqualTo("2");
        assertThat(Fa3Codes.p19Field("USTAWA")).isEqualTo("P_19A");
    }

    @Test
    void escapesAmpersandAndLessThanAndKeepsDiacritics() throws Exception {
        String name = "Zakład „Żółć” & Syn <Kraków>";
        byte[] xml = builder.build(vat(ISSUE, null, new Party(BUYER_NIP, name, "ul. Długa 1", "30-001 Kraków", "PL"),
                new Payment("PRZELEW", null, null), false, null));
        String raw = new String(xml, StandardCharsets.UTF_8);

        assertThat(raw).contains("&amp;").contains("&lt;").doesNotContain("& Syn").doesNotContain("<Kraków>");
        assertThat(raw).contains("Zakład „Żółć”");
        Fa3Schema.validate(xml);
        assertThat(text(parse(xml), "//f:Podmiot2/f:DaneIdentyfikacyjne/f:Nazwa")).isEqualTo(name);
    }

    @Test
    void controlCharactersAreStrippedSoTheDocumentStaysValid() throws Exception {
        String name = "Firma\u0000 \u0007Test\u001F￾\uD800 sp. z o.o.";
        byte[] xml = builder.build(vat(ISSUE, null, new Party(BUYER_NIP, name, "ul. A\u000B 1", null, "PL"),
                new Payment("PRZELEW", null, null), false, null));

        Fa3Schema.validate(xml);
        Document doc = parse(xml);
        assertThat(text(doc, "//f:Podmiot2/f:DaneIdentyfikacyjne/f:Nazwa")).isEqualTo("Firma Test sp. z o.o.");
        assertThat(text(doc, "//f:Podmiot2/f:Adres/f:AdresL1")).isEqualTo("ul. A 1");
    }

    // ------------------------------------------------------------------------------------------ ZAL / ROZ

    @Test
    void zalCarriesOrderValueAndAdvanceAmounts() throws Exception {
        Fa3Invoice inv = new Fa3Invoice("ZAL", "FZ/2026/12/0001", ISSUE, ISSUE.minusDays(1), null, seller(),
                buyer(BUYER_NIP),
                List.of(new Line(1, "Zaliczka", "usł.", BigDecimal.ONE, new BigDecimal("500.0000"),
                        new BigDecimal("500.00"), "23", false)),
                List.of(new RateTotal("23", new BigDecimal("500.00"), new BigDecimal("115.00"))), new BigDecimal("615.00"),
                new Payment("KARTA", null, "PL27114020040000300201355387"), false, null, null, List.of(),
                new OrderValue(new BigDecimal("1230.00"), List.of(new OrderLine(1, "Towar testowy A", "szt.",
                        BigDecimal.TEN, new BigDecimal("100.0000"), new BigDecimal("1000.00"), null, "23", false))),
                ISSUE.minusDays(1));

        Document doc = valid(inv);

        assertThat(text(doc, "//f:Fa/f:RodzajFaktury")).isEqualTo("ZAL");
        assertThat(text(doc, "//f:Fa/f:P_6")).isEqualTo("2026-12-06");
        assertThat(text(doc, "//f:Fa/f:P_13_1")).isEqualTo("500.00");
        assertThat(text(doc, "//f:Fa/f:P_14_1")).isEqualTo("115.00");
        assertThat(text(doc, "//f:Fa/f:P_15")).isEqualTo("615.00");
        assertThat(count(doc, "//f:Fa/f:FaWiersz")).isZero();
        assertThat(text(doc, "//f:Platnosc/f:Zaplacono")).isEqualTo("1");
        assertThat(text(doc, "//f:Platnosc/f:DataZaplaty")).isEqualTo("2026-12-06");
        assertThat(text(doc, "//f:Platnosc/f:FormaPlatnosci")).isEqualTo("2");
        assertThat(count(doc, "//f:Platnosc/f:RachunekBankowy")).isZero();
        assertThat(text(doc, "//f:Zamowienie/f:WartoscZamowienia")).isEqualTo("1230.00");
        assertThat(text(doc, "//f:Zamowienie/f:ZamowienieWiersz/f:NrWierszaZam")).isEqualTo("1");
        assertThat(text(doc, "//f:Zamowienie/f:ZamowienieWiersz/f:P_7Z")).isEqualTo("Towar testowy A");
        assertThat(text(doc, "//f:Zamowienie/f:ZamowienieWiersz/f:P_8BZ")).isEqualTo("10");
        assertThat(text(doc, "//f:Zamowienie/f:ZamowienieWiersz/f:P_11NettoZ")).isEqualTo("1000.00");
        assertThat(text(doc, "//f:Zamowienie/f:ZamowienieWiersz/f:P_11VatZ")).isEqualTo("230.00");
        assertThat(text(doc, "//f:Zamowienie/f:ZamowienieWiersz/f:P_12Z")).isEqualTo("23");
        assertThat(elements(doc)).isEqualTo(elements(parse(sample("zal.xml"))));
    }

    @Test
    void rozListsAdvanceInvoicesAndAmountDue() throws Exception {
        Fa3Invoice inv = new Fa3Invoice("ROZ", "FV/2026/12/00003", ISSUE, ISSUE, null, seller(), buyer(BUYER_NIP),
                List.of(new Line(1, "Towar testowy A", "szt.", BigDecimal.TEN, new BigDecimal("100.0000"),
                        new BigDecimal("1000.00"), "23", false)),
                List.of(new RateTotal("23", new BigDecimal("500.00"), new BigDecimal("115.00"))), new BigDecimal("615.00"),
                new Payment("PRZELEW", ISSUE.plusDays(14), null), false, null, null,
                List.of(new AdvanceRef("FZ/2026/12/0001", SELLER_NIP + "-20261207-0A1B2C3D4E5F-6A"),
                        new AdvanceRef("FZ/2026/12/0002", null)),
                null, null);

        Document doc = valid(inv);

        assertThat(text(doc, "//f:Fa/f:RodzajFaktury")).isEqualTo("ROZ");
        assertThat(text(doc, "//f:FakturaZaliczkowa[1]/f:NrKSeFFaZaliczkowej"))
                .isEqualTo(SELLER_NIP + "-20261207-0A1B2C3D4E5F-6A");
        assertThat(text(doc, "//f:FakturaZaliczkowa[2]/f:NrKSeFZN")).isEqualTo("1");
        assertThat(text(doc, "//f:FakturaZaliczkowa[2]/f:NrFaZaliczkowej")).isEqualTo("FZ/2026/12/0002");
        // full delivered value in the lines, the amount due in P_13/P_14/P_15, no second deduction in Rozliczenie
        assertThat(text(doc, "//f:FaWiersz/f:P_11")).isEqualTo("1000.00");
        assertThat(text(doc, "//f:Fa/f:P_13_1")).isEqualTo("500.00");
        assertThat(text(doc, "//f:Fa/f:P_14_1")).isEqualTo("115.00");
        assertThat(text(doc, "//f:Fa/f:P_15")).isEqualTo("615.00");
        assertThat(count(doc, "//f:Fa/f:Rozliczenie")).isZero();
    }

    // ------------------------------------------------------------------------------------------ KOR

    @Test
    void korHasStanPrzedPairsAndDaneFaKorygowanejWithKsefNumber() throws Exception {
        String ksef = SELLER_NIP + "-20261207-2F9D2B000000-57";
        Document doc = valid(kor("KOR", new Correction("Zwrot części towaru", "FV/2026/12/00001", ISSUE.minusDays(3),
                ksef, null)));

        assertThat(text(doc, "//f:Fa/f:RodzajFaktury")).isEqualTo("KOR");
        assertThat(text(doc, "//f:Fa/f:PrzyczynaKorekty")).isEqualTo("Zwrot części towaru");
        assertThat(text(doc, "//f:Fa/f:TypKorekty")).isEqualTo("2");
        assertThat(text(doc, "//f:DaneFaKorygowanej/f:DataWystFaKorygowanej")).isEqualTo("2026-12-04");
        assertThat(text(doc, "//f:DaneFaKorygowanej/f:NrFaKorygowanej")).isEqualTo("FV/2026/12/00001");
        assertThat(text(doc, "//f:DaneFaKorygowanej/f:NrKSeF")).isEqualTo("1");
        assertThat(text(doc, "//f:DaneFaKorygowanej/f:NrKSeFFaKorygowanej")).isEqualTo(ksef);
        assertThat(count(doc, "//f:FaWiersz")).isEqualTo(2);
        assertThat(text(doc, "//f:FaWiersz[1]/f:NrWierszaFa")).isEqualTo("1");
        assertThat(text(doc, "//f:FaWiersz[1]/f:StanPrzed")).isEqualTo("1");
        assertThat(text(doc, "//f:FaWiersz[1]/f:P_8B")).isEqualTo("10");
        assertThat(text(doc, "//f:FaWiersz[2]/f:NrWierszaFa")).isEqualTo("2");
        assertThat(count(doc, "//f:FaWiersz[2]/f:StanPrzed")).isZero();
        assertThat(text(doc, "//f:FaWiersz[2]/f:P_8B")).isEqualTo("8");
        assertThat(text(doc, "//f:Fa/f:P_13_1")).isEqualTo("-200.00");
        assertThat(text(doc, "//f:Fa/f:P_15")).isEqualTo("-246.00");
        assertThat(count(doc, "//f:Fa/f:P_15ZK")).isZero();
        // money goes back to the buyer: no seller payment terms; otherwise the sample's element set
        assertThat(count(doc, "//f:Fa/f:Platnosc")).isZero();
        Set<String> expected = new TreeSet<>(elements(parse(sample("kor.xml"))));
        expected.removeAll(Set.of("Platnosc", "TerminPlatnosci", "Termin", "FormaPlatnosci"));
        assertThat(elements(doc)).isEqualTo(expected);
    }

    @Test
    void correctionWithPositiveGrossKeepsItsPaymentForm() throws Exception {
        Fa3Invoice raise = new Fa3Invoice("KOR", "FK/2026/12/00002", ISSUE, ISSUE, null, seller(), buyer(BUYER_NIP),
                List.of(new Line(1, "Towar", "szt.", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN, "23", true),
                        new Line(2, "Towar", "szt.", BigDecimal.ONE, new BigDecimal("20"), new BigDecimal("20.00"), "23",
                                false)),
                List.of(new RateTotal("23", BigDecimal.TEN, new BigDecimal("2.30"))), new BigDecimal("12.30"),
                new Payment("PRZELEW", null, "PL27114020040000300201355387"), false, null,
                new Correction("Dopłata", "FV/2026/12/00001", ISSUE, null, null), List.of(), null, null);

        Document doc = valid(raise);

        assertThat(text(doc, "//f:Platnosc/f:FormaPlatnosci")).isEqualTo("6");
        assertThat(text(doc, "//f:Platnosc/f:RachunekBankowy/f:NrRB")).isEqualTo("PL27114020040000300201355387");
    }

    @Test
    void korOfNotApplicableOriginalUsesNrKSeFN() throws Exception {
        Document doc = valid(kor("KOR_ROZ", new Correction("Rabat", "FV/2026/12/00001", ISSUE, null,
                new BigDecimal("615.00"))));

        assertThat(text(doc, "//f:Fa/f:RodzajFaktury")).isEqualTo("KOR_ROZ");
        assertThat(text(doc, "//f:Fa/f:P_15ZK")).isEqualTo("615.00");
        assertThat(count(doc, "//f:Fa/f:FaWiersz")).isEqualTo(2);
        assertThat(text(doc, "//f:DaneFaKorygowanej/f:NrKSeFN")).isEqualTo("1");
        assertThat(count(doc, "//f:DaneFaKorygowanej/f:NrKSeF")).isZero();
        assertThat(count(doc, "//f:DaneFaKorygowanej/f:NrKSeFFaKorygowanej")).isZero();
    }

    @Test
    void korZalWritesTheOrderAsUnchangedPairsAndNoLines() throws Exception {
        OrderLine a = new OrderLine(1, "Towar testowy A", "szt.", BigDecimal.TEN, new BigDecimal("100.0000"),
                new BigDecimal("1000.00"), new BigDecimal("230.00"), "23", true);
        OrderLine a2 = new OrderLine(2, "Towar testowy A", "szt.", BigDecimal.TEN, new BigDecimal("100.0000"),
                new BigDecimal("1000.00"), new BigDecimal("230.00"), "23", false);
        Fa3Invoice inv = new Fa3Invoice("KOR_ZAL", "FK/2026/12/00003", ISSUE, ISSUE, null, seller(), buyer(BUYER_NIP),
                List.of(new Line(1, "Zaliczka", "usł.", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("500.00"),
                        "23", true)),
                List.of(new RateTotal("23", new BigDecimal("-50.00"), new BigDecimal("-11.50"))), new BigDecimal("-61.50"),
                new Payment("PRZELEW", null, null), false, null,
                new Correction("Zwrot zaliczki", "FZ/2026/12/0001", ISSUE, null, new BigDecimal("615.00")), List.of(),
                new OrderValue(new BigDecimal("1230.00"), List.of(a, a2)), null);

        Document doc = valid(inv);

        assertThat(text(doc, "//f:Fa/f:RodzajFaktury")).isEqualTo("KOR_ZAL");
        assertThat(text(doc, "//f:Fa/f:P_15ZK")).isEqualTo("615.00");
        assertThat(count(doc, "//f:FaWiersz")).isZero();
        assertThat(text(doc, "//f:Zamowienie/f:WartoscZamowienia")).isEqualTo("1230.00");
        assertThat(count(doc, "//f:Zamowienie/f:ZamowienieWiersz")).isEqualTo(2);
        assertThat(text(doc, "//f:ZamowienieWiersz[1]/f:NrWierszaZam")).isEqualTo("1");
        assertThat(text(doc, "//f:ZamowienieWiersz[1]/f:StanPrzedZ")).isEqualTo("1");
        assertThat(text(doc, "//f:ZamowienieWiersz[2]/f:NrWierszaZam")).isEqualTo("2");
        assertThat(count(doc, "//f:ZamowienieWiersz[2]/f:StanPrzedZ")).isZero();
        assertThat(text(doc, "//f:ZamowienieWiersz[2]/f:P_11VatZ")).isEqualTo("230.00");
        assertThat(count(doc, "//f:Platnosc")).isZero();
        // read back by a later correction: only the rows after it, as the declared order
        Fa3Invoice.OrderValue read = Fa3Orders.read(builder.build(inv));
        assertThat(read.grossTotal()).isEqualByComparingTo("1230.00");
        assertThat(read.lines()).singleElement().satisfies(l -> {
            assertThat(l.before()).isFalse();
            assertThat(l.vat()).isEqualByComparingTo("230.00");
            assertThat(l.vatCode()).isEqualTo("23");
        });
    }

    @Test
    void orderVatIsTakenAsGivenAndComputedOnlyWhenMissing() throws Exception {
        Fa3Invoice inv = new Fa3Invoice("ZAL", "FZ/2026/12/0002", ISSUE, ISSUE, null, seller(), buyer(BUYER_NIP),
                List.of(), List.of(new RateTotal("23", new BigDecimal("8.13"), new BigDecimal("1.87"))),
                new BigDecimal("10.00"), new Payment("PRZELEW", null, null), false, null, null, List.of(),
                new OrderValue(new BigDecimal("1.24"), List.of(
                        new OrderLine(1, "A", "szt.", BigDecimal.ONE, null, new BigDecimal("0.33"),
                                new BigDecimal("0.08"), "23", false),
                        new OrderLine(2, "B", "szt.", BigDecimal.ONE, null, new BigDecimal("0.33"), null, "23", false),
                        new OrderLine(3, "C", "szt.", BigDecimal.ONE, null, new BigDecimal("0.50"), null, "ZW", false))),
                ISSUE);

        Document doc = valid(inv);

        assertThat(text(doc, "//f:ZamowienieWiersz[1]/f:P_11VatZ")).isEqualTo("0.08");
        assertThat(text(doc, "//f:ZamowienieWiersz[2]/f:P_11VatZ")).isEqualTo("0.08");
        assertThat(text(doc, "//f:ZamowienieWiersz[3]/f:P_11VatZ")).isEqualTo("0.00");
        assertThat(text(doc, "//f:ZamowienieWiersz[3]/f:P_12Z")).isEqualTo("zw");
        assertThat(count(doc, "//f:ZamowienieWiersz/f:P_9AZ")).isZero();
        assertThat(Fa3Orders.read(builder.build(inv)).lines()).extracting(OrderLine::vatCode)
                .containsExactly("23", "23", "ZW");
    }

    @Test
    void fromP12IsTheInverseOfP12() {
        for (String code : List.of("23", "8", "5", "0", "ZW", "NP")) {
            assertThat(Fa3Codes.fromP12(Fa3Codes.p12(code))).isEqualTo(code);
        }
        assertThat(Fa3Codes.fromP12("np II")).isEqualTo("NP");
        assertThatThrownBy(() -> Fa3Codes.fromP12("oo")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Fa3Codes.fromP12(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void documentWithoutOrderReadsAsNoOrder() {
        assertThat(Fa3Orders.read(builder.build(vat(ISSUE, null, buyer(BUYER_NIP), new Payment("PRZELEW", null, null),
                false, null)))).isNull();
        assertThatThrownBy(() -> Fa3Orders.read("<!DOCTYPE x []><x/>".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void unitPricesKeepTheirDecimalsAndQuantitiesDropTrailingZeros() throws Exception {
        Fa3Invoice inv = new Fa3Invoice("VAT", "FV/2026/12/00004", ISSUE, ISSUE, null, seller(), buyer(BUYER_NIP),
                List.of(new Line(1, "Towar", "kg", new BigDecimal("2.500"), new BigDecimal("3.3333"),
                        new BigDecimal("8.33"), "23", false)),
                List.of(new RateTotal("23", new BigDecimal("8.33"), new BigDecimal("1.92"))), new BigDecimal("10.25"),
                new Payment("PRZELEW", null, null), false, null, null, List.of(), null, null);

        Document doc = valid(inv);

        assertThat(text(doc, "//f:FaWiersz/f:P_8B")).isEqualTo("2.5");
        assertThat(text(doc, "//f:FaWiersz/f:P_9A")).isEqualTo("3.3333");
    }

    // ------------------------------------------------------------------------------------------ helpers

    static Party seller() {
        return new Party(SELLER_NIP, "Testowy Sprzedawca Sp. z o.o.", "ul. Testowa 1", "00-001 Warszawa", "PL");
    }

    static Party buyer(String nip) {
        return new Party(nip, "Testowy Nabywca S.A.", "ul. Przykładowa 2", "30-001 Kraków", "PL");
    }

    /** The lines and totals of {@code samples/vat.xml}. */
    static Fa3Invoice vat(LocalDate saleDate, LocalDate saleDateFrom, Party buyer, Payment payment, boolean split,
                          Exemption exemption) {
        return new Fa3Invoice("VAT", "FV/2026/12/00001", ISSUE, saleDate, saleDateFrom, seller(), buyer,
                List.of(new Line(1, "Towar testowy A", "szt.", new BigDecimal("10.000"), new BigDecimal("100.0000"),
                                new BigDecimal("1000.00"), "23", false),
                        new Line(2, "Towar testowy B", "szt.", new BigDecimal("2.000"), new BigDecimal("50.0000"),
                                new BigDecimal("100.00"), "8", false)),
                List.of(new RateTotal("23", new BigDecimal("1000.00"), new BigDecimal("230.00")),
                        new RateTotal("8", new BigDecimal("100.00"), new BigDecimal("8.00"))),
                new BigDecimal("1338.00"), payment, split, exemption, null, List.of(), null, null);
    }

    /** The rows and totals of {@code samples/kor.xml}: 10 → 8 pcs at 100.00. */
    static Fa3Invoice kor(String kind, Correction correction) {
        return new Fa3Invoice(kind, "FK/2026/12/00001", ISSUE, ISSUE, null, seller(), buyer(BUYER_NIP),
                List.of(new Line(1, "Towar testowy A", "szt.", new BigDecimal("10.000"), new BigDecimal("100.0000"),
                                new BigDecimal("1000.00"), "23", true),
                        new Line(2, "Towar testowy A", "szt.", new BigDecimal("8.000"), new BigDecimal("100.0000"),
                                new BigDecimal("800.00"), "23", false)),
                List.of(new RateTotal("23", new BigDecimal("-200.00"), new BigDecimal("-46.00"))),
                new BigDecimal("-246.00"), new Payment("PRZELEW", ISSUE.plusDays(14), null), false, null, correction,
                List.of(), null, null);
    }

    Document valid(Fa3Invoice inv) throws Exception {
        byte[] xml = builder.build(inv);
        Fa3Schema.validate(xml);
        return parse(xml);
    }

    static byte[] sample(String name) throws Exception {
        return Fa3Xml.sample(name);
    }

    static Document parse(byte[] xml) throws Exception {
        return Fa3Xml.parse(xml);
    }

    static Set<String> elements(Document doc) {
        return Fa3Xml.elements(doc);
    }

    static String text(Document doc, String path) throws Exception {
        return Fa3Xml.text(doc, path);
    }

    static int count(Document doc, String path) throws Exception {
        return Fa3Xml.count(doc, path);
    }
}
