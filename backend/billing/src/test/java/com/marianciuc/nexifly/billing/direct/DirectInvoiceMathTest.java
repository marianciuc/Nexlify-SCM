package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.PlannedLine;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.SaleDates;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.UnitChoice;
import com.marianciuc.nexifly.commons.error.DomainException;

/** Money rules of direct invoices (spec §4.3, §11.1; plan decision 3). */
class DirectInvoiceMathTest {

    private static final UUID L1 = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final UUID L2 = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    private static final UUID P1 = UUID.fromString("00000000-0000-0000-0000-0000000000c1");

    // ------------------------------------------------------------------------------------------ cumulative share

    @Test
    void cumulativeShareRoundsHalfEven() {
        assertThat(DirectInvoiceMath.cumulativeNet(new BigDecimal("0.05"), 2, 0, 1)).isEqualByComparingTo("0.02");
        assertThat(DirectInvoiceMath.cumulativeNet(new BigDecimal("0.05"), 2, 1, 2)).isEqualByComparingTo("0.03");
    }

    @Test
    void threePartialSharesTelescopeToLineNet() {
        BigDecimal lineNet = new BigDecimal("10.01");
        BigDecimal a = DirectInvoiceMath.cumulativeNet(lineNet, 3, 0, 1);
        BigDecimal b = DirectInvoiceMath.cumulativeNet(lineNet, 3, 1, 2);
        BigDecimal c = DirectInvoiceMath.cumulativeNet(lineNet, 3, 2, 3);

        assertThat(a).isEqualByComparingTo("3.34");
        assertThat(b).isEqualByComparingTo("3.33");
        assertThat(c).isEqualByComparingTo("3.34");
        assertThat(a.add(b).add(c)).isEqualByComparingTo(lineNet);
        assertThat(a.scale()).isEqualTo(2);
    }

    @Test
    void emptyRangeOrZeroBaseIsZero() {
        assertThat(DirectInvoiceMath.cumulativeNet(new BigDecimal("10.00"), 4, 2, 2)).isEqualByComparingTo("0.00");
        assertThat(DirectInvoiceMath.cumulativeNet(new BigDecimal("10.00"), 0, 0, 0)).isEqualByComparingTo("0.00");
    }

    // ------------------------------------------------------------------------------------------ unit choice

    @Test
    void quantityInOrderUnitWhenDivisible() {
        UnitChoice u = DirectInvoiceMath.unit(24, 3, 36, "karton", "szt.", new BigDecimal("24.0000"));

        assertThat(u.quantity()).isEqualByComparingTo("2");
        assertThat(u.unit()).isEqualTo("karton");
        assertThat(u.unitPriceNet()).isEqualByComparingTo("24.0000");
        assertThat(DirectInvoiceMath.cumulativeNet(new BigDecimal("72.00"), 36, 0, 24)).isEqualByComparingTo("48.00");
    }

    @Test
    void quantityInBaseUnitWithPricePerBaseUnitScale4() {
        UnitChoice u = DirectInvoiceMath.unit(30, 3, 36, "karton", "szt.", new BigDecimal("24.0000"));

        assertThat(u.quantity()).isEqualByComparingTo("30");
        assertThat(u.unit()).isEqualTo("szt.");
        assertThat(u.unitPriceNet()).isEqualByComparingTo("2.0000");
        assertThat(u.unitPriceNet().scale()).isEqualTo(4);
        assertThat(DirectInvoiceMath.cumulativeNet(new BigDecimal("72.00"), 36, 0, 30)).isEqualByComparingTo("60.00");

        UnitChoice pack = DirectInvoiceMath.unit(1, 1, 3, "3-pak", "szt.", new BigDecimal("10.0000"));
        assertThat(pack.unit()).isEqualTo("szt.");
        assertThat(pack.unitPriceNet()).isEqualByComparingTo("3.3333");
    }

    @Test
    void sameUnitOrMissingBaseUnitKeepsTheOrderUnitLabel() {
        UnitChoice same = DirectInvoiceMath.unit(7, 10, 10, "szt.", "szt.", new BigDecimal("1.5000"));
        assertThat(same.quantity()).isEqualByComparingTo("7");
        assertThat(same.unit()).isEqualTo("szt.");

        UnitChoice noBase = DirectInvoiceMath.unit(5, 1, 12, "karton", null, new BigDecimal("12.0000"));
        assertThat(noBase.unit()).isEqualTo("karton");
        assertThat(noBase.unitPriceNet()).isEqualByComparingTo("1.0000");
    }

    // ------------------------------------------------------------------------------------------ totals

    @Test
    void vatIsPerRateOnSumOfNets() {
        List<RateTotal> totals = DirectInvoiceMath.totals(List.of(planned(L1, "0.03", "23"), planned(L2, "0.03", "23")));

        assertThat(totals).hasSize(1);
        assertThat(totals.getFirst().vatCode()).isEqualTo("23");
        assertThat(totals.getFirst().net()).isEqualByComparingTo("0.06");
        assertThat(totals.getFirst().vat()).isEqualByComparingTo("0.01");
        assertThat(totals.getFirst().gross()).isEqualByComparingTo("0.07");
    }

    @Test
    void zwZeroAndNpCarryNoVat() {
        List<RateTotal> totals = DirectInvoiceMath.totals(List.of(planned(L1, "10.00", "ZW"), planned(L2, "20.00", "0"),
                planned(UUID.randomUUID(), "30.00", "NP"), planned(UUID.randomUUID(), "100.00", "8"),
                planned(UUID.randomUUID(), "100.00", "5")));

        assertThat(totals).extracting(RateTotal::vatCode).containsExactly("8", "5", "0", "ZW", "NP");
        assertThat(totals).filteredOn(t -> List.of("0", "ZW", "NP").contains(t.vatCode()))
                .allSatisfy(t -> {
                    assertThat(t.vat()).isEqualByComparingTo("0.00");
                    assertThat(t.gross()).isEqualByComparingTo(t.net());
                });
        assertThat(totals.getFirst().vat()).isEqualByComparingTo("8.00");
        assertThat(DirectInvoiceMath.vatOf(new BigDecimal("100.00"), "23")).isEqualByComparingTo("23.00");
    }

    // ------------------------------------------------------------------------------------------ sale dates

    @Test
    void saleDatesSingleDayOrPeriod() {
        List<InvoiceSource.Issue> issues = List.of(
                issue(LocalDate.of(2026, 12, 2), L1, 5),
                issue(LocalDate.of(2026, 12, 4), L1, 5));

        SaleDates period = DirectInvoiceMath.saleDates(issues, Map.of(L1, new int[] {3, 8}));
        assertThat(period.from()).isEqualTo(LocalDate.of(2026, 12, 2));
        assertThat(period.to()).isEqualTo(LocalDate.of(2026, 12, 4));

        SaleDates single = DirectInvoiceMath.saleDates(issues, Map.of(L1, new int[] {0, 5}));
        assertThat(single.from()).isNull();
        assertThat(single.to()).isEqualTo(LocalDate.of(2026, 12, 2));
    }

    @Test
    void saleDatesIgnoreLinesNotInTheInvoiceAndAreEmptyWithoutWz() {
        List<InvoiceSource.Issue> issues = List.of(issue(LocalDate.of(2026, 12, 1), L2, 4),
                issue(LocalDate.of(2026, 12, 3), L1, 2));

        SaleDates d = DirectInvoiceMath.saleDates(issues, Map.of(L1, new int[] {0, 2}));
        assertThat(d.from()).isNull();
        assertThat(d.to()).isEqualTo(LocalDate.of(2026, 12, 3));

        SaleDates none = DirectInvoiceMath.saleDates(List.of(), Map.of(L1, new int[] {0, 2}));
        assertThat(none.to()).isNull();
    }

    // ------------------------------------------------------------------------------------------ planning

    @Test
    void planDirectTakesIssuedNotYetInvoicedAndSkipsStornoedLines() {
        InvoiceSource src = source(
                line(L1, 10, 10, 6, "szt.", "10.0000", "100.00", "23"),
                line(L2, 4, 4, 1, "szt.", "5.0000", "20.00", "8"));

        List<PlannedLine> plan = DirectInvoiceMath.planDirect(src, Map.of(L1, 2, L2, 3));

        assertThat(plan).hasSize(1);
        PlannedLine p = plan.getFirst();
        assertThat(p.orderLineId()).isEqualTo(L1);
        assertThat(p.fromBase()).isEqualTo(2);
        assertThat(p.toBase()).isEqualTo(6);
        assertThat(p.quantity()).isEqualByComparingTo("4");
        assertThat(p.net()).isEqualByComparingTo("40.00");
        assertThat(p.vatCode()).isEqualTo("23");
        assertThat(p.productId()).isEqualTo(P1);
    }

    @Test
    void planDirectRefusesAnUnpricedLineWithSomethingToInvoice() {
        InvoiceSource src = source(line(L1, 10, 10, 6, "szt.", null, null, "23"));

        assertThatThrownBy(() -> DirectInvoiceMath.planDirect(src, Map.of()))
                .isInstanceOf(DomainException.class)
                .satisfies(e -> {
                    assertThat(((DomainException) e).getCode()).isEqualTo("INVOICE_ORDER_PRICE_MISSING");
                    assertThat(((DomainException) e).getHttpStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                });
        // nothing issued on the unpriced line → nothing to price
        assertThat(DirectInvoiceMath.planDirect(source(line(L1, 10, 10, 0, "szt.", null, null, "23")), Map.of()))
                .isEmpty();
    }

    @Test
    void planProformaCoversEveryLineInOrderUnit() {
        InvoiceSource src = source(
                line(L1, 3, 36, 0, "karton", "24.0000", "72.00", "23"),
                line(L2, 0, 0, 0, "szt.", "1.0000", "0.00", "23"));

        List<PlannedLine> plan = DirectInvoiceMath.planProforma(src);

        assertThat(plan).hasSize(1);
        assertThat(plan.getFirst().quantity()).isEqualByComparingTo("3");
        assertThat(plan.getFirst().unit()).isEqualTo("karton");
        assertThat(plan.getFirst().net()).isEqualByComparingTo("72.00");
        assertThat(plan.getFirst().fromBase()).isZero();
        assertThat(plan.getFirst().toBase()).isEqualTo(36);

        assertThatThrownBy(() -> DirectInvoiceMath.planProforma(source(line(L1, 1, 1, 0, "szt.", null, null, "23"))))
                .isInstanceOf(DomainException.class)
                .hasFieldOrPropertyWithValue("code", "INVOICE_ORDER_PRICE_MISSING");
    }

    // ------------------------------------------------------------------------------------------ fixtures

    private static PlannedLine planned(UUID lineId, String net, String code) {
        return new PlannedLine(lineId, P1, "S", "N", 0, 1, BigDecimal.ONE, "szt.", new BigDecimal(net), new BigDecimal(net),
                code);
    }

    private static InvoiceSource.Issue issue(LocalDate date, UUID lineId, int base) {
        return new InvoiceSource.Issue(UUID.randomUUID(), "WZ/" + date, date, date.atStartOfDay().toInstant(java.time.ZoneOffset.UTC),
                List.of(new InvoiceSource.IssueLine(lineId, base)));
    }

    private static InvoiceSource.Line line(UUID id, int qty, int base, int issued, String unit, String price, String net,
                                           String vat) {
        return new InvoiceSource.Line(id, 1, P1, "SKU-" + id.toString().substring(34), "Towar", unit, "szt.", qty, base,
                issued, price == null ? null : new BigDecimal(price), net == null ? null : new BigDecimal(net), null, vat);
    }

    private static InvoiceSource source(InvoiceSource.Line... lines) {
        return new InvoiceSource(UUID.randomUUID(), UUID.randomUUID(), "ZS/1", "CONFIRMED", LocalDate.of(2026, 12, 1),
                null, 14, null, null, null, null, List.of(lines), List.of());
    }
}
