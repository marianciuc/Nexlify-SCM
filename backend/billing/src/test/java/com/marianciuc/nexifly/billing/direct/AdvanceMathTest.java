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
import com.marianciuc.nexifly.billing.direct.AdvanceMath.Settlement;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;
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

    // ------------------------------------------------------------------------------------------ settle

    private static RateTotal invoiceAt(String code, String net) {
        BigDecimal n = new BigDecimal(net);
        BigDecimal v = DirectInvoiceMath.vatOf(n, code);
        return new RateTotal(code, n, v, n.add(v));
    }

    /** What is left of a remainder after a deduction. */
    private static AdvanceRemainder minus(AdvanceRemainder r, Deduction d) {
        return new AdvanceRemainder(r.advanceInvoiceId(), r.issuedAt(), r.vatCode(), r.gross().subtract(d.gross()),
                r.net().subtract(d.net()), r.vat().subtract(d.vat()));
    }

    @Test
    void fullyDeductedCodeNeverGoesNegativeInNetOrVat() {
        RatePart adv = AdvanceMath.part("23", new BigDecimal("247.24"));
        assertThat(adv.net()).isEqualByComparingTo("201.01");
        assertThat(adv.vat()).isEqualByComparingTo("46.23");
        AdvanceRemainder r = new AdvanceRemainder(A1, T1, "23", adv.gross(), adv.net(), adv.vat());
        RateTotal unit = invoiceAt("23", "100.50"); // VAT 23.12 (HALF_UP of 23.115), gross 123.62
        assertThat(unit.vat()).isEqualByComparingTo("23.12");

        Settlement roz1 = AdvanceMath.settle(List.of(r), List.of(unit));
        assertThat(roz1.due()).singleElement().satisfies(d -> {
            assertThat(d.gross()).isEqualByComparingTo("0.00");
            assertThat(d.net()).isEqualByComparingTo("0.00");
            assertThat(d.vat()).isEqualByComparingTo("0.00");
        });
        Deduction d1 = roz1.deductions().getFirst();
        assertThat(d1.gross()).isEqualByComparingTo("123.62");
        assertThat(d1.net()).isEqualByComparingTo("100.50");
        assertThat(d1.vat()).isEqualByComparingTo("23.12");
        AdvanceRemainder left = minus(r, d1); // 123.62 = 100.51 + 23.11

        Settlement roz2 = AdvanceMath.settle(List.of(left), List.of(unit));
        assertThat(roz2.due()).singleElement().satisfies(d -> {
            assertThat(d.gross()).isEqualByComparingTo("0.00");
            assertThat(d.net()).isEqualByComparingTo("0.00"); // not −0.01
            assertThat(d.vat()).isEqualByComparingTo("0.00"); // not +0.01
        });
        Deduction d2 = roz2.deductions().getFirst();
        assertThat(d2.gross()).isEqualByComparingTo("123.62"); // gross exact: 123.62 + 123.62 = 247.24
        assertThat(d2.net().signum()).isPositive();
        assertThat(d2.vat().signum()).isPositive();
        assertThat(d2.net().add(d2.vat())).isEqualByComparingTo(d2.gross());
        assertThat(minus(left, d2).gross()).isEqualByComparingTo("0.00");
    }

    @Test
    void partialTakeNeverTakesMoreNetOrVatThanItsRemainderHas() {
        // a drifted remainder: 0.03 gross of which 0.03 VAT and no net
        AdvanceRemainder r = new AdvanceRemainder(A1, T1, "23", new BigDecimal("0.03"), new BigDecimal("0.00"),
                new BigDecimal("0.03"));
        Deduction d = AdvanceMath.deduct(List.of(r), gross("23", "0.02")).getFirst();
        assertThat(d.gross()).isEqualByComparingTo("0.02");
        assertThat(d.net()).isEqualByComparingTo("0.00");
        assertThat(d.vat()).isEqualByComparingTo("0.02");

        AdvanceRemainder r2 = new AdvanceRemainder(A1, T1, "23", new BigDecimal("0.03"), new BigDecimal("0.03"),
                new BigDecimal("0.00"));
        Deduction e = AdvanceMath.deduct(List.of(r2), gross("23", "0.02")).getFirst();
        assertThat(e.net()).isEqualByComparingTo("0.02");
        assertThat(e.vat()).isEqualByComparingTo("0.00");
    }

    @Test
    void settleWithoutAdvancesDuesTheInvoice() {
        Settlement s = AdvanceMath.settle(List.of(), List.of(invoiceAt("23", "100.00"), invoiceAt("ZW", "5.00")));
        assertThat(s.deductions()).isEmpty();
        assertThat(s.dueNet()).isEqualByComparingTo("105.00");
        assertThat(s.dueVat()).isEqualByComparingTo("23.00");
    }

    /**
     * Invariants over random advances and settlement invoices (fixed seed): (a) per code the due gross, net and VAT
     * are ≥ 0, net + VAT = gross, and 0 gross means 0 net and VAT; (b) a partial take stays within its remainder's
     * net and VAT, every deduction is positive in gross and non-negative in net and VAT, and an open remainder is
     * never negative; (c) the gross deducted from an advance part over its life is exactly the part's gross.
     */
    @Test
    void settlementInvariantsHoldForRandomAdvancesAndInvoices() {
        java.util.Random rnd = new java.util.Random(20261207L);
        List<String> allCodes = List.of("23", "8", "5", "0");
        for (int c = 0; c < 4000; c++) {
            List<String> codes = allCodes.stream().filter(x -> rnd.nextInt(3) > 0).toList();
            if (codes.isEmpty()) {
                codes = List.of("23");
            }
            Map<String, BigDecimal> orderGross = new LinkedHashMap<>();
            for (String code : codes) {
                orderGross.put(code, cents(rnd, 1, 100_000));
            }
            List<AdvanceRemainder> ledger = new java.util.ArrayList<>();
            Map<String, BigDecimal> partGross = new java.util.HashMap<>();
            int advances = 1 + rnd.nextInt(3);
            for (int a = 0; a < advances; a++) {
                UUID id = new UUID(0, a + 1);
                for (RatePart p : AdvanceMath.split(cents(rnd, 1, 60_000), orderGross)) {
                    ledger.add(new AdvanceRemainder(id, T1.plusSeconds(a), p.vatCode(), p.gross(), p.net(), p.vat()));
                    partGross.put(id + "/" + p.vatCode(), p.gross());
                }
            }
            Map<String, BigDecimal> taken = new java.util.HashMap<>();
            int invoices = 1 + rnd.nextInt(4);
            for (int i = 0; i <= invoices; i++) {
                boolean last = i == invoices; // a final large invoice consumes everything that is left
                List<RateTotal> totals = new java.util.ArrayList<>();
                for (String code : codes) {
                    if (last || rnd.nextInt(4) > 0) {
                        totals.add(invoiceAt(code, (last ? cents(rnd, 1_000_000, 1_000_001) : cents(rnd, 1, 25_000))
                                .toPlainString()));
                    }
                }
                List<AdvanceRemainder> open = ledger.stream().filter(r -> r.gross().signum() > 0).toList();
                Settlement s = AdvanceMath.settle(open, totals);
                String ctx = "case " + c + " invoice " + i;
                for (RateTotal t : totals) {
                    RateTotal due = s.due().stream().filter(d -> d.vatCode().equals(t.vatCode())).findFirst().orElseThrow();
                    BigDecimal deducted = s.deductions().stream().filter(d -> d.vatCode().equals(t.vatCode()))
                            .map(Deduction::gross).reduce(BigDecimal.ZERO, BigDecimal::add);
                    assertThat(due.gross()).as(ctx).isEqualByComparingTo(t.gross().subtract(deducted));
                    assertThat(due.gross().signum()).as(ctx).isNotNegative();
                    assertThat(due.net().signum()).as(ctx + " due net " + due).isNotNegative();
                    assertThat(due.vat().signum()).as(ctx + " due vat " + due).isNotNegative();
                    assertThat(due.net().add(due.vat())).as(ctx).isEqualByComparingTo(due.gross());
                    if (due.gross().signum() == 0) {
                        assertThat(due.net().signum()).as(ctx).isZero();
                        assertThat(due.vat().signum()).as(ctx).isZero();
                    }
                }
                for (Deduction d : s.deductions()) {
                    AdvanceRemainder r = open.stream().filter(x -> x.advanceInvoiceId().equals(d.advanceInvoiceId())
                            && x.vatCode().equals(d.vatCode())).findFirst().orElseThrow();
                    assertThat(d.gross().signum()).as(ctx).isPositive();
                    assertThat(d.net().signum()).as(ctx).isNotNegative();
                    assertThat(d.vat().signum()).as(ctx).isNotNegative();
                    assertThat(d.net().add(d.vat())).as(ctx).isEqualByComparingTo(d.gross());
                    assertThat(d.gross()).as(ctx).isLessThanOrEqualTo(r.gross());
                    if (d.gross().compareTo(r.gross()) < 0) {
                        assertThat(d.net()).as(ctx + " partial net").isLessThanOrEqualTo(r.net());
                        assertThat(d.vat()).as(ctx + " partial vat").isLessThanOrEqualTo(r.vat());
                    }
                    ledger.set(ledger.indexOf(r), minus(r, d));
                    taken.merge(d.advanceInvoiceId() + "/" + d.vatCode(), d.gross(), BigDecimal::add);
                }
                for (AdvanceRemainder r : ledger) {
                    if (r.gross().signum() > 0) {
                        assertThat(r.net().signum()).as(ctx + " open remainder " + r).isNotNegative();
                        assertThat(r.vat().signum()).as(ctx + " open remainder " + r).isNotNegative();
                    }
                }
            }
            for (Map.Entry<String, BigDecimal> e : partGross.entrySet()) {
                assertThat(taken.getOrDefault(e.getKey(), BigDecimal.ZERO)).as("case " + c + " part " + e.getKey())
                        .isEqualByComparingTo(e.getValue());
            }
        }
    }

    /** A random amount in [fromCents, toCents) grosze. */
    private static BigDecimal cents(java.util.Random rnd, int fromCents, int toCents) {
        return BigDecimal.valueOf(fromCents + (long) rnd.nextInt(toCents - fromCents), 2);
    }
}
