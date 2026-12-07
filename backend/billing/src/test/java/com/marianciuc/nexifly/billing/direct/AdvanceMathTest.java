package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.AdvanceMath.AdvanceRemainder;
import com.marianciuc.nexifly.billing.direct.AdvanceMath.Deduction;
import com.marianciuc.nexifly.billing.direct.AdvanceMath.RatePart;
import org.junit.jupiter.api.Test;

/** Advance split and FIFO deduction (spec §4.5, plan decision 4). */
class AdvanceMathTest {

    private static final UUID A1 = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID A2 = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    private static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-02T10:00:00Z");

    private static Map<String, BigDecimal> gross(String... codeAmount) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (int i = 0; i < codeAmount.length; i += 2) {
            out.put(codeAmount[i], new BigDecimal(codeAmount[i + 1]));
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------ split

    @Test
    void splitProportionalToOrderGross() {
        List<RatePart> parts = AdvanceMath.split(new BigDecimal("1000.00"), gross("23", "1230.00", "8", "540.00"));

        assertThat(parts).extracting(RatePart::vatCode).containsExactly("23", "8");
        assertThat(parts.get(0).gross()).isEqualByComparingTo("694.92");
        assertThat(parts.get(1).gross()).isEqualByComparingTo("305.08");
        assertThat(parts.get(0).gross().add(parts.get(1).gross())).isEqualByComparingTo("1000.00");
    }

    @Test
    void splitRemainderGoesToLargestGroupTieToHigherRate() {
        List<RatePart> parts = AdvanceMath.split(new BigDecimal("100.00"),
                gross("5", "100.00", "8", "100.00", "23", "100.00"));

        assertThat(parts).extracting(RatePart::vatCode).containsExactly("23", "8", "5");
        assertThat(parts).extracting(p -> p.gross().toPlainString()).containsExactly("33.34", "33.33", "33.33");
    }

    @Test
    void splitRemainderGoesToLargestGroupEvenAtLowerRate() {
        List<RatePart> parts = AdvanceMath.split(new BigDecimal("100.00"), gross("23", "100.00", "8", "200.00"));

        // 33.333… and 66.666… → 33.33 + 66.67 = 100.00: no remainder; a 0.01 one would have gone to the 8 % group
        assertThat(parts).extracting(p -> p.gross().toPlainString()).containsExactly("33.33", "66.67");
        List<RatePart> odd = AdvanceMath.split(new BigDecimal("0.02"), gross("23", "100.00", "8", "200.00", "5", "100.00"));
        assertThat(odd.stream().map(RatePart::gross).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("0.02");
        assertThat(odd).allSatisfy(p -> assertThat(p.gross().signum()).isPositive());
    }

    @Test
    void splitIgnoresCodesWithoutOrderGross() {
        List<RatePart> parts = AdvanceMath.split(new BigDecimal("10.00"), gross("23", "50.00", "8", "0.00"));

        assertThat(parts).hasSize(1);
        assertThat(parts.getFirst().gross()).isEqualByComparingTo("10.00");
        assertThat(AdvanceMath.split(new BigDecimal("10.00"), gross())).isEmpty();
    }

    @Test
    void netAndVatOfAPart() {
        RatePart p = AdvanceMath.part("23", new BigDecimal("33.34"));

        assertThat(p.net()).isEqualByComparingTo("27.11");
        assertThat(p.vat()).isEqualByComparingTo("6.23");
        assertThat(p.net().scale()).isEqualTo(2);
    }

    @Test
    void zeroZwNpPartIsAllNet() {
        for (String code : List.of("0", "ZW", "NP")) {
            RatePart p = AdvanceMath.part(code, new BigDecimal("12.34"));
            assertThat(p.net()).isEqualByComparingTo("12.34");
            assertThat(p.vat()).isEqualByComparingTo("0.00");
        }
    }

    // ------------------------------------------------------------------------------------------ deduct

    @Test
    void deductFifoNeverAboveInvoiceGrossPerCode() {
        List<AdvanceRemainder> fifo = List.of(
                new AdvanceRemainder(A2, T2, "23", new BigDecimal("200.00"), new BigDecimal("162.60"), new BigDecimal("37.40")),
                new AdvanceRemainder(A1, T1, "23", new BigDecimal("100.00"), new BigDecimal("81.30"), new BigDecimal("18.70")));

        List<Deduction> d = AdvanceMath.deduct(fifo, gross("23", "150.00"));

        assertThat(d).hasSize(2);
        assertThat(d.get(0).advanceInvoiceId()).isEqualTo(A1);
        assertThat(d.get(0).gross()).isEqualByComparingTo("100.00");
        assertThat(d.get(0).net()).isEqualByComparingTo("81.30"); // whole remainder: its exact net and VAT
        assertThat(d.get(0).vat()).isEqualByComparingTo("18.70");
        assertThat(d.get(1).advanceInvoiceId()).isEqualTo(A2);
        assertThat(d.get(1).gross()).isEqualByComparingTo("50.00");
        assertThat(d.get(1).net()).isEqualByComparingTo("40.65"); // 50 × 100 / 123 = 40.6504
        assertThat(d.get(1).vat()).isEqualByComparingTo("9.35");
    }

    @Test
    void lastConsumptionTakesExactRemainder() {
        // a remainder whose net does not follow from its gross (earlier partial consumptions rounded)
        List<AdvanceRemainder> fifo = List.of(
                new AdvanceRemainder(A1, T1, "23", new BigDecimal("123.00"), new BigDecimal("100.01"), new BigDecimal("22.99")));

        List<Deduction> d = AdvanceMath.deduct(fifo, gross("23", "500.00"));

        assertThat(d).singleElement().satisfies(x -> {
            assertThat(x.gross()).isEqualByComparingTo("123.00");
            assertThat(x.net()).isEqualByComparingTo("100.01");
            assertThat(x.vat()).isEqualByComparingTo("22.99");
        });
    }

    @Test
    void codeWithoutInvoiceAmountKeepsItsAdvance() {
        List<AdvanceRemainder> fifo = List.of(
                new AdvanceRemainder(A1, T1, "8", new BigDecimal("54.00"), new BigDecimal("50.00"), new BigDecimal("4.00")),
                new AdvanceRemainder(A1, T1, "23", new BigDecimal("123.00"), new BigDecimal("100.00"), new BigDecimal("23.00")));

        List<Deduction> d = AdvanceMath.deduct(fifo, gross("23", "61.50", "5", "10.00"));

        assertThat(d).singleElement().satisfies(x -> {
            assertThat(x.vatCode()).isEqualTo("23");
            assertThat(x.gross()).isEqualByComparingTo("61.50");
            assertThat(x.net()).isEqualByComparingTo("50.00");
            assertThat(x.vat()).isEqualByComparingTo("11.50");
        });
    }

    @Test
    void zeroOrMissingRemainderOrInvoiceAmountDeductsNothing() {
        List<AdvanceRemainder> fifo = List.of(
                new AdvanceRemainder(A1, T1, "23", new BigDecimal("0.00"), new BigDecimal("0.00"), new BigDecimal("0.00")),
                new AdvanceRemainder(A2, T2, "ZW", new BigDecimal("20.00"), new BigDecimal("20.00"), new BigDecimal("0.00")));

        assertThat(AdvanceMath.deduct(fifo, gross("23", "100.00", "ZW", "0.00"))).isEmpty();
        assertThat(AdvanceMath.deduct(List.of(), gross("23", "100.00"))).isEmpty();
        assertThat(AdvanceMath.deduct(fifo, gross("ZW", "5.00"))).singleElement()
                .satisfies(x -> {
                    assertThat(x.net()).isEqualByComparingTo("5.00");
                    assertThat(x.vat()).isEqualByComparingTo("0.00");
                });
    }
}
