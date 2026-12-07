package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Builder;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Schema;
import org.junit.jupiter.api.Test;

/** {@link Fa3Mapper}: stored amounts first, the fallbacks for invoices issued before V3, parties and references. */
class Fa3MapperTest {

    static final Instant ISSUED = Instant.parse("2026-12-07T10:00:00Z");

    final InvoiceRateTotals rateTotals = mock(InvoiceRateTotals.class);
    final InvoiceRepository invoices = mock(InvoiceRepository.class);
    final AdvanceLedgers ledgers = mock(AdvanceLedgers.class);
    final Fa3Mapper mapper = new Fa3Mapper(rateTotals, invoices, ledgers);

    @Test
    void vatInvoiceUsesStoredRateTotalsAndHeaderGross() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "VAT");
        inv.addLine(line("10.000", "100.0000", "1000.00", "23"));
        when(rateTotals.find(inv.getId())).thenReturn(List.of(
                new RateTotal("23", new BigDecimal("1000.00"), new BigDecimal("230.00"), new BigDecimal("1230.00"))));

        Fa3Invoice fa = mapper.map(inv, null, null);

        assertThat(fa.faKind()).isEqualTo("VAT");
        assertThat(fa.issueDate()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(fa.totals()).containsExactly(new Fa3Invoice.RateTotal("23", new BigDecimal("1000.00"),
                new BigDecimal("230.00")));
        assertThat(fa.totalGross()).isEqualByComparingTo("1230.00");
        assertThat(fa.lines()).singleElement().satisfies(l -> {
            assertThat(l.no()).isEqualTo(1);
            assertThat(l.before()).isFalse();
        });
        assertThat(fa.payment().method()).isEqualTo("PRZELEW");
        assertThat(fa.payment().dueDate()).isEqualTo(LocalDate.of(2026, 12, 21));
        assertThat(fa.payment().bankAccount()).isEqualTo("PL27114020040000300201355387");
        assertThat(fa.exemption()).isNull();
        assertThat(fa.correction()).isNull();
        assertThat(fa.advances()).isEmpty();
        assertThat(fa.order()).isNull();
    }

    @Test
    void invoiceWithoutStoredTotalsComputesVatPerRateFromItsLines() {
        Invoice inv = invoice(InvoiceKind.DIRECT, null);
        inv.addLine(line("1.000", "0.3333", "0.33", "23"));
        inv.addLine(line("1.000", "0.3333", "0.33", "23"));
        inv.addLine(line("1.000", "10.0000", "10.00", "ZW"));
        inv.setExemptionBasisKind("USTAWA");
        inv.setExemptionBasisText("art. 43");
        when(rateTotals.find(inv.getId())).thenReturn(List.of());

        Fa3Invoice fa = mapper.map(inv, List.of(), null);

        assertThat(fa.faKind()).isEqualTo("VAT");
        assertThat(fa.totals()).containsExactly(
                new Fa3Invoice.RateTotal("23", new BigDecimal("0.66"), new BigDecimal("0.15")),
                new Fa3Invoice.RateTotal("ZW", new BigDecimal("10.00"), new BigDecimal("0.00")));
        assertThat(fa.exemption()).isEqualTo(new Fa3Invoice.Exemption("USTAWA", "art. 43"));
    }

    @Test
    void rozSubtractsTheStoredDeductionsPerCode() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "ROZ");
        inv.addLine(line("10.000", "100.0000", "1000.00", "23"));
        when(rateTotals.find(inv.getId())).thenReturn(List.of(
                new RateTotal("23", new BigDecimal("1000.00"), new BigDecimal("230.00"), new BigDecimal("1230.00"))));
        Invoice zal1 = advance("FZ/2026/12/0001", ISSUED.minusSeconds(60), "1111111111-20261207-0A1B2C3D4E5F-6A");
        Invoice zal2 = advance("FZ/2026/12/0002", ISSUED.minusSeconds(30), null);
        ledgerOf(inv, zal2, zal1);

        Fa3Invoice fa = mapper.map(inv, List.of(deduction(zal1, "300.00", "243.90", "56.10"),
                deduction(zal2, "315.00", "256.10", "58.90")), null);

        assertThat(fa.totals()).containsExactly(new Fa3Invoice.RateTotal("23", new BigDecimal("500.00"),
                new BigDecimal("115.00")));
        assertThat(fa.advances()).containsExactly(
                new Fa3Invoice.AdvanceRef("FZ/2026/12/0001", "1111111111-20261207-0A1B2C3D4E5F-6A"),
                new Fa3Invoice.AdvanceRef("FZ/2026/12/0002", null));
    }

    @Test
    void rozReferencesEveryCountingAdvanceIssuedBeforeItWhateverItDeducted() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "ROZ");
        when(rateTotals.find(inv.getId())).thenReturn(List.of());
        Invoice open = advance("FZ/2026/12/0001", ISSUED.minusSeconds(60), null);
        Invoice consumed = advance("FZ/2026/12/0002", ISSUED.minusSeconds(50), null);
        Invoice sameInstant = advance("FZ/2026/12/0003", ISSUED, null);
        Invoice later = advance("FZ/2026/12/0004", ISSUED.plusSeconds(60), null);
        ledgerOf(inv, later, sameInstant, consumed, open);

        assertThat(mapper.map(inv, List.of(), null).advances()).containsExactly(
                new Fa3Invoice.AdvanceRef("FZ/2026/12/0001", null), new Fa3Invoice.AdvanceRef("FZ/2026/12/0002", null),
                new Fa3Invoice.AdvanceRef("FZ/2026/12/0003", null));

        inv.setSalesOrderId(null);
        assertThat(mapper.map(inv, List.of(), null).advances()).isEmpty();
    }

    @Test
    void advanceTakesItsPartsAndTheOrderFromTheSnapshot() {
        Invoice inv = invoice(InvoiceKind.ADVANCE, null);
        inv.setAdvancePaidAt(LocalDate.of(2026, 12, 6));
        inv.setSaleDate(LocalDate.of(2026, 12, 6));
        InvoiceLine part = line("1.000", "500.0000", "500.00", "23");
        part.setVat(new BigDecimal("115.00"));
        inv.addLine(part);
        when(rateTotals.find(inv.getId())).thenReturn(List.of());
        InvoiceSource src = new InvoiceSource(UUID.randomUUID(), inv.getIssuerCompanyId(), "ZS/1", "CONFIRMED",
                LocalDate.of(2026, 12, 1), null, 14, null, new BigDecimal("1000.00"), null, null,
                List.of(new InvoiceSource.Line(UUID.randomUUID(), 1, UUID.randomUUID(), "A", null, "szt.", "szt.", 10,
                                10, 0, new BigDecimal("100.0000"), new BigDecimal("1000.00"), new BigDecimal("1230.00"), "23"),
                        new InvoiceSource.Line(UUID.randomUUID(), 2, UUID.randomUUID(), null, null, "szt.", "szt.", 1,
                                1, 0, null, null, null, "8")),
                List.of());

        Fa3Invoice fa = mapper.map(inv, List.of(), Fa3Mapper.order(src));

        assertThat(fa.faKind()).isEqualTo("ZAL");
        assertThat(fa.totals()).containsExactly(new Fa3Invoice.RateTotal("23", new BigDecimal("500.00"),
                new BigDecimal("115.00")));
        assertThat(fa.advancePaidAt()).isEqualTo(LocalDate.of(2026, 12, 6));
        assertThat(fa.order().grossTotal()).isEqualByComparingTo("1230.00");
        assertThat(fa.order().lines()).singleElement().satisfies(l -> {
            assertThat(l.name()).isEqualTo("A");
            assertThat(l.quantity()).isEqualByComparingTo("10");
            assertThat(l.vat()).isEqualByComparingTo("230.00"); // the snapshot's line gross − net
            assertThat(l.before()).isFalse();
        });
        assertThat(mapper.map(inv, List.of(), null).order()).isNull();
    }

    @Test
    void correctionWritesPairsAndTheOriginalsReference() {
        Invoice original = invoice(InvoiceKind.DIRECT, "VAT");
        original.setIssuedAt(Instant.parse("2026-12-01T23:30:00Z")); // 2 December in Warsaw
        original.setKsefNumber("1111111111-20261202-0A1B2C3D4E5F-6A");
        Invoice kor = invoice(InvoiceKind.DIRECT_CORRECTION, null);
        kor.setCorrectsInvoiceId(original.getId());
        kor.setReason("Zwrot");
        kor.setDueAt(null);
        InvoiceLine row = line("8.000", "100.0000", "800.00", "23");
        row.setVat(new BigDecimal("184.00"));
        row.setBeforeQuantity(new BigDecimal("10.000"));
        row.setBeforeUnitPriceNet(new BigDecimal("100.0000"));
        row.setBeforeNet(new BigDecimal("1000.00"));
        row.setBeforeVatCode("23");
        kor.addLine(row);
        when(invoices.findById(original.getId())).thenReturn(Optional.of(original));
        when(rateTotals.find(kor.getId())).thenReturn(List.of());

        Fa3Invoice fa = mapper.map(kor, null, null);

        assertThat(fa.faKind()).isEqualTo("KOR");
        assertThat(fa.lines()).extracting(Fa3Invoice.Line::no, Fa3Invoice.Line::before, l -> l.net().toPlainString())
                .containsExactly(org.assertj.core.groups.Tuple.tuple(1, true, "1000.00"),
                        org.assertj.core.groups.Tuple.tuple(2, false, "800.00"));
        assertThat(fa.totals()).containsExactly(new Fa3Invoice.RateTotal("23", new BigDecimal("-200.00"),
                new BigDecimal("-46.00")));
        assertThat(fa.correction()).isEqualTo(new Fa3Invoice.Correction("Zwrot", original.getNumber(),
                LocalDate.of(2026, 12, 2), "1111111111-20261202-0A1B2C3D4E5F-6A", null));
        assertThat(fa.payment().dueDate()).isNull();

        original.setKsefNumber(" ");
        assertThat(mapper.map(kor, null, null).correction().originalKsefNumber()).isNull();
        when(invoices.findById(original.getId())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> mapper.map(kor, null, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void orderLineWithoutGrossLeavesItsVatToTheBuilder() {
        InvoiceSource src = new InvoiceSource(UUID.randomUUID(), UUID.randomUUID(), "ZS/1", "CONFIRMED",
                LocalDate.of(2026, 12, 1), null, 14, null, new BigDecimal("100.00"), null, null,
                List.of(new InvoiceSource.Line(UUID.randomUUID(), 1, UUID.randomUUID(), null, "SKU-1", "szt.", "szt.", 1,
                        1, 0, new BigDecimal("100.0000"), new BigDecimal("100.00"), null, "23")),
                List.of());

        assertThat(Fa3Mapper.order(src).lines()).singleElement().satisfies(l -> {
            assertThat(l.name()).isEqualTo("SKU-1");
            assertThat(l.vat()).isNull();
        });
        assertThat(Fa3Mapper.beforeAndAfter(null)).isNull();
    }

    @Test
    void advanceCorrectionCarriesThePaymentBeforeAndTheDeclaredOrderAsUnchangedPairs() {
        Invoice zal = advance("FZ/2026/12/0001", ISSUED.minusSeconds(600), null);
        zal.setGross(new BigDecimal("615.00"));
        Invoice first = correctionOf(zal, "KOR_ZAL", "FK/2026/12/00001", "-100.00");
        Invoice cancelled = correctionOf(zal, "KOR_ZAL", "FK/2026/12/00002", "-50.00");
        cancelled.setStatus(com.marianciuc.nexifly.billing.invoice.InvoiceStatus.CANCELLED);
        Invoice second = correctionOf(zal, "KOR_ZAL", "FK/2026/12/00003", "-15.00");
        Invoice third = correctionOf(zal, "KOR_ZAL", "FK/2026/12/00004", "-1.00");
        when(invoices.findById(zal.getId())).thenReturn(Optional.of(zal));
        when(invoices.findByCorrectsInvoiceIdIn(List.of(zal.getId()))).thenReturn(List.of(third, second, cancelled, first));
        when(rateTotals.find(any())).thenReturn(List.of(new RateTotal("23", new BigDecimal("-12.20"),
                new BigDecimal("-2.80"), new BigDecimal("-15.00"))));
        Fa3Invoice.OrderValue declared = new Fa3Invoice.OrderValue(new BigDecimal("1230.00"), List.of(
                new Fa3Invoice.OrderLine(1, "A", "szt.", BigDecimal.TEN, new BigDecimal("100.0000"),
                        new BigDecimal("1000.00"), new BigDecimal("230.00"), "23", false)));

        Fa3Invoice fa = mapper.map(second, null, declared);

        assertThat(fa.faKind()).isEqualTo("KOR_ZAL");
        // the advance paid (615.00) after the live corrections issued before this one (−100.00); not the cancelled one
        assertThat(fa.correction().amountBefore()).isEqualByComparingTo("515.00");
        assertThat(fa.totalGross()).isEqualByComparingTo("-15.00");
        assertThat(fa.order().grossTotal()).isEqualByComparingTo("1230.00");
        assertThat(fa.order().lines()).extracting(Fa3Invoice.OrderLine::no, Fa3Invoice.OrderLine::before)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(1, true), org.assertj.core.groups.Tuple.tuple(2, false));
        assertThat(fa.order().lines().get(0)).usingRecursiveComparison().ignoringFields("no", "before")
                .isEqualTo(fa.order().lines().get(1));
        assertThat(mapper.map(first, null, declared).correction().amountBefore()).isEqualByComparingTo("615.00");
        assertThat(mapper.map(third, null, declared).correction().amountBefore()).isEqualByComparingTo("500.00");
        valid(fa);
    }

    @Test
    void settlementCorrectionCarriesTheAmountDueBeforeAndNoOrder() {
        Invoice roz = invoice(InvoiceKind.DIRECT, "ROZ");
        roz.setGross(new BigDecimal("615.00"));
        Invoice first = correctionOf(roz, "KOR_ROZ", "FK/2026/12/00001", "-615.00");
        Invoice second = correctionOf(roz, "KOR_ROZ", "FK/2026/12/00002", "123.00");
        when(invoices.findById(roz.getId())).thenReturn(Optional.of(roz));
        when(invoices.findByCorrectsInvoiceIdIn(List.of(roz.getId()))).thenReturn(List.of(first, second));
        when(rateTotals.find(any())).thenReturn(List.of());

        Fa3Invoice fa = mapper.map(second, null, new Fa3Invoice.OrderValue(BigDecimal.ONE, List.of()));

        assertThat(fa.correction().amountBefore()).isEqualByComparingTo("0.00");
        assertThat(fa.order()).isNull();
        assertThat(mapper.map(first, null, null).correction().amountBefore()).isEqualByComparingTo("615.00");
    }

    @Test
    void rozOverTwoFullyConsumedSmallAdvancesShowsNonNegativeAmountsDue() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "ROZ");
        inv.setGross(BigDecimal.ZERO.setScale(2));
        inv.addLine(line("1.000", "0.1100", "0.11", "23"));
        // the ROZ's own totals: net 0.11, VAT 0.03, gross 0.14 — exactly the two advances of 0.07 each
        List<RateTotal> invoiceTotals = List.of(new RateTotal("23", new BigDecimal("0.11"), new BigDecimal("0.03"),
                new BigDecimal("0.14")));
        when(rateTotals.find(inv.getId())).thenReturn(invoiceTotals);
        Invoice zal1 = advance("FZ/2026/12/0001", ISSUED.minusSeconds(60), null);
        Invoice zal2 = advance("FZ/2026/12/0002", ISSUED.minusSeconds(30), null);
        ledgerOf(inv, zal1, zal2);
        AdvanceMath.RatePart part = AdvanceMath.part("23", new BigDecimal("0.07"));
        AdvanceMath.Settlement settled = AdvanceMath.settle(List.of(
                new AdvanceMath.AdvanceRemainder(zal1.getId(), zal1.getIssuedAt(), "23", part.gross(), part.net(),
                        part.vat()),
                new AdvanceMath.AdvanceRemainder(zal2.getId(), zal2.getIssuedAt(), "23", part.gross(), part.net(),
                        part.vat())), invoiceTotals);
        List<InvoiceAdvance> rows = settled.deductions().stream().map(d -> {
            InvoiceAdvance r = new InvoiceAdvance();
            r.setId(UUID.randomUUID());
            r.setAdvanceInvoiceId(d.advanceInvoiceId());
            r.setVatCode(d.vatCode());
            r.setGross(d.gross());
            r.setNet(d.net());
            r.setVat(d.vat());
            return r;
        }).toList();

        Fa3Invoice fa = mapper.map(inv, rows, null);

        assertThat(rows).hasSize(2);
        assertThat(fa.totals()).singleElement().satisfies(t -> {
            assertThat(t.net()).isEqualByComparingTo("0.00");
            assertThat(t.vat()).isEqualByComparingTo("0.00");
        });
        assertThat(fa.totalGross()).isEqualByComparingTo("0.00");
        assertThat(fa.advances()).hasSize(2);
        valid(fa);
    }

    @Test
    void rozWhoseStoredDeductionsExceedItsTotalsIsABug() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "ROZ");
        when(rateTotals.find(inv.getId())).thenReturn(List.of(new RateTotal("23", new BigDecimal("0.11"),
                new BigDecimal("0.03"), new BigDecimal("0.14"))));
        Invoice zal = advance("FZ/2026/12/0001", ISSUED.minusSeconds(60), null);
        ledgerOf(inv, zal);

        assertThatThrownBy(() -> mapper.map(inv, List.of(deduction(zal, "0.14", "0.10", "0.04")), null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("negative");
        assertThatThrownBy(() -> mapper.map(inv, List.of(deduction(zal, "0.14", "0.12", "0.02")), null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void countriesAreUpperCased() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "VAT");
        inv.setBuyerCountry(" de ");
        inv.setIssuerCountry("pl");
        assertThat(Fa3Mapper.buyer(inv).country()).isEqualTo("DE");
        assertThat(Fa3Mapper.seller(inv).country()).isEqualTo("PL");
        assertThat(Fa3Mapper.country(" ")).isNull();
        assertThat(Fa3Mapper.country(null)).isNull();
    }

    @Test
    void partiesUseStructuredAddressesAndPlainNips() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "VAT");
        inv.setIssuerNip("PL 712-290-34-51");
        inv.setIssuerStreet(null);
        inv.setIssuerAddress("ul. Zemborzycka 112, 20-445 Lublin");
        inv.setBuyerNip(" ");
        inv.setBuyerStreet(null);
        inv.setBuyerPostalCode("80-557");
        inv.setBuyerCity("Gdańsk");

        assertThat(Fa3Mapper.seller(inv)).isEqualTo(new Fa3Invoice.Party("7122903451", "Agro-Pol",
                "ul. Zemborzycka 112, 20-445 Lublin", null, "PL"));
        assertThat(Fa3Mapper.buyer(inv)).isEqualTo(new Fa3Invoice.Party(null, "Hurtownia", null, "80-557 Gdańsk", null));

        inv.setIssuerStreet("ul. Zemborzycka 112");
        inv.setIssuerPostalCode("20-445");
        inv.setIssuerCity("Lublin");
        inv.setBuyerPostalCode(null);
        inv.setBuyerCity(null);
        inv.setBuyerAddress("Rynek 1, Kraków");
        assertThat(Fa3Mapper.seller(inv).addressLine2()).isEqualTo("20-445 Lublin");
        assertThat(Fa3Mapper.buyer(inv).addressLine1()).isEqualTo("Rynek 1, Kraków");
        assertThat(Fa3Mapper.nip(null)).isNull();
    }

    @Test
    void proformaHasNoFa3Kind() {
        assertThatThrownBy(() -> Fa3Mapper.faKind(invoice(InvoiceKind.PROFORMA, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Fa3Mapper.faKind(invoice(InvoiceKind.DIRECT_CORRECTION, null))).isEqualTo("KOR");
        assertThat(Fa3Mapper.faKind(invoice(InvoiceKind.ADVANCE, null))).isEqualTo("ZAL");
        assertThat(Fa3Mapper.faKind(invoice(InvoiceKind.DIRECT, "ROZ"))).isEqualTo("ROZ");
    }

    // ------------------------------------------------------------------------------------------ helpers

    static Invoice invoice(InvoiceKind kind, String faKind) {
        Invoice inv = new Invoice();
        inv.setId(UUID.randomUUID());
        inv.setKind(kind);
        inv.setFaKind(faKind);
        inv.setNumber(kind.series() + "/2026/12/00001");
        inv.setIssuedAt(ISSUED);
        inv.setDueAt(Instant.parse("2026-12-21T10:00:00Z"));
        inv.setIssuerCompanyId(UUID.randomUUID());
        inv.setSalesOrderId(UUID.randomUUID());
        inv.setIssuerName("Agro-Pol");
        inv.setIssuerNip("7122903451");
        inv.setIssuerAddress("ul. Zemborzycka 112, 20-445 Lublin");
        inv.setIssuerIban("PL27114020040000300201355387");
        inv.setIssuerCountry("PL");
        inv.setBuyerName("Hurtownia");
        inv.setGross(new BigDecimal("1230.00"));
        return inv;
    }

    static InvoiceLine line(String qty, String price, String net, String code) {
        InvoiceLine l = new InvoiceLine();
        l.setId(UUID.randomUUID());
        l.setName("Towar");
        l.setUnit("szt.");
        l.setQuantity(new BigDecimal(qty));
        l.setUnitPriceNet(new BigDecimal(price));
        l.setNet(new BigDecimal(net));
        l.setVat(DirectInvoiceMath.vatOf(new BigDecimal(net), code));
        l.setVatCode(code);
        return l;
    }

    /** The mapped invoice builds into a document the FA(3) schema accepts. */
    static void valid(Fa3Invoice fa) {
        Fa3Schema.validate(new Fa3Builder(java.time.Clock.fixed(ISSUED, java.time.ZoneOffset.UTC)).build(fa));
    }

    void ledgerOf(Invoice roz, Invoice... advances) {
        when(ledgers.ledger(roz.getIssuerCompanyId(), roz.getSalesOrderId())).thenReturn(
                new AdvanceLedgers.AdvanceLedger(List.of(advances), java.util.Map.of(), List.of()));
    }

    static Invoice correctionOf(Invoice original, String faKind, String number, String gross) {
        Invoice c = invoice(InvoiceKind.DIRECT_CORRECTION, faKind);
        c.setNumber(number);
        c.setCorrectsInvoiceId(original.getId());
        c.setReason("Korekta");
        c.setGross(new BigDecimal(gross));
        c.setDueAt(null);
        c.setIssuerCompanyId(original.getIssuerCompanyId());
        return c;
    }

    static Invoice advance(String number, Instant issuedAt, String ksef) {
        Invoice a = invoice(InvoiceKind.ADVANCE, "ZAL");
        a.setNumber(number);
        a.setIssuedAt(issuedAt);
        a.setKsefNumber(ksef);
        return a;
    }

    static InvoiceAdvance deduction(Invoice advance, String gross, String net, String vat) {
        InvoiceAdvance d = new InvoiceAdvance();
        d.setId(UUID.randomUUID());
        d.setAdvanceInvoiceId(advance.getId());
        d.setVatCode("23");
        d.setGross(new BigDecimal(gross));
        d.setNet(new BigDecimal(net));
        d.setVat(new BigDecimal(vat));
        return d;
    }
}
