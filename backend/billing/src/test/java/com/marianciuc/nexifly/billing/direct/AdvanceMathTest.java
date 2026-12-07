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
        assertThat(d.get(0).net()).isEqualByComparingTo("81.30"); // net/VAT split from the gross taken
        assertThat(d.get(0).vat()).isEqualByComparingTo("18.70");
        assertThat(d.get(1).advanceInvoiceId()).isEqualTo(A2);
        assertThat(d.get(1).gross()).isEqualByComparingTo("50.00");
        assertThat(d.get(1).net()).isEqualByComparingTo("40.65"); // 50 × 100 / 123 = 40.6504
        assertThat(d.get(1).vat()).isEqualByComparingTo("9.35");
    }

    @Test
    void lastConsumptionTakesExactRemainder() {
        // remainders are tracked in gross only: the whole remaining gross is taken, net/VAT split from that gross
        List<AdvanceRemainder> fifo = List.of(
                new AdvanceRemainder(A1, T1, "23", new BigDecimal("123.01"), new BigDecimal("100.01"), new BigDecimal("23.00")));

        List<Deduction> d = AdvanceMath.deduct(fifo, gross("23", "500.00"));

        assertThat(d).singleElement().satisfies(x -> {
            assertThat(x.gross()).isEqualByComparingTo("123.01");
            assertThat(x.net()).isEqualByComparingTo("100.01"); // 123.01 / 1.23 = 100.008
            assertThat(x.vat()).isEqualByComparingTo("23.00");
        });
        Settlement s = AdvanceMath.settle(fifo, List.of(invoiceAt("23", "500.00")));
        assertThat(s.deductions()).singleElement().satisfies(x -> assertThat(x.gross()).isEqualByComparingTo("123.01"));
        assertThat(s.due()).singleElement().satisfies(x -> {
            assertThat(x.gross()).isEqualByComparingTo("491.99"); // 615.00 − 123.01
            assertThat(x.net()).isEqualByComparingTo("399.99");   // part(491.99).net = 399.991…
            assertThat(x.vat()).isEqualByComparingTo("92.00");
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

    /** What is left of a remainder after a deduction: tracked in gross, its net/VAT split from that gross. */
    private static AdvanceRemainder minus(AdvanceRemainder r, Deduction d) {
        return remainder(r.advanceInvoiceId(), r.issuedAt(), r.vatCode(), r.gross().subtract(d.gross()));
    }

    private static AdvanceRemainder remainder(UUID id, Instant at, String code, BigDecimal gross) {
        RatePart p = AdvanceMath.part(code, gross);
        return new AdvanceRemainder(id, at, code, p.gross(), p.net(), p.vat());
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
        AdvanceRemainder left = minus(r, d1); // 123.62 left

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
    void settleWithoutAdvancesDuesTheInvoice() {
        Settlement s = AdvanceMath.settle(List.of(), List.of(invoiceAt("23", "100.00"), invoiceAt("ZW", "5.00")));
        assertThat(s.deductions()).isEmpty();
        assertThat(s.dueNet()).isEqualByComparingTo("105.00");
        assertThat(s.dueVat()).isEqualByComparingTo("23.00");
    }

    @Test
    void threeSettlementsOfADriftedAdvanceStayAtZero() {
        RatePart adv = AdvanceMath.part("23", new BigDecimal("569.46"));
        assertThat(adv.net()).isEqualByComparingTo("462.98");
        assertThat(adv.vat()).isEqualByComparingTo("106.48");
        AdvanceRemainder r = remainder(A1, T1, "23", adv.gross());
        for (String net : List.of("87.77", "144.60", "230.59")) {
            RateTotal inv = invoiceAt("23", net);
            Settlement s = AdvanceMath.settle(List.of(r), List.of(inv));
            assertThat(s.due()).as(net).singleElement().satisfies(d -> {
                assertThat(d.gross()).isEqualByComparingTo("0.00");
                assertThat(d.net()).isEqualByComparingTo("0.00");
                assertThat(d.vat()).isEqualByComparingTo("0.00");
            });
            Deduction d = s.deductions().getFirst();
            assertThat(d.gross()).as(net).isEqualByComparingTo(inv.gross());
            assertThat(d.net()).as(net).isEqualByComparingTo(inv.net());   // driven by the invoice
            assertThat(d.vat()).as(net).isEqualByComparingTo(inv.vat());
            r = minus(r, d);
        }
        assertThat(r.gross()).isEqualByComparingTo("0.01"); // 569.46 − 107.96 − 177.86 − 283.63

        // the reviewer's drifted remainder before ROZ3 (net/VAT accumulated from earlier rows): only its gross counts
        AdvanceRemainder drifted = new AdvanceRemainder(A1, T1, "23", new BigDecimal("283.64"), new BigDecimal("230.61"),
                new BigDecimal("53.03"));
        Settlement roz3 = AdvanceMath.settle(List.of(drifted), List.of(invoiceAt("23", "230.59")));
        assertThat(roz3.due()).singleElement().satisfies(d -> {
            assertThat(d.net()).isEqualByComparingTo("0.00");
            assertThat(d.vat()).isEqualByComparingTo("0.00");
        });
        assertThat(roz3.deductions()).singleElement().satisfies(d -> {
            assertThat(d.gross()).isEqualByComparingTo("283.63");
            assertThat(d.net()).isEqualByComparingTo("230.59");
            assertThat(d.vat()).isEqualByComparingTo("53.04");
        });
    }

    /**
     * Invariants over random advances and settlement invoices (fixed seed, amounts weighted toward grosze):
     * (A) per code due net, VAT ≥ 0, net + VAT = gross, 0 gross ⇒ 0 net and VAT, due net ≤ N, due VAT ≤ V;
     * (B) every row gross > 0, 0 ≤ net ≤ gross, VAT = gross − net; (C) per code Σ row gross = min(G, R),
     * Σ row net = N − due net, Σ row VAT = V − due VAT, and an advance part's lifetime deducted gross is exactly its
     * gross once consumed and never more; (D) the invoice's due totals are the sums over its codes.
     */
    @Test
    void settlementInvariantsHoldForRandomAdvancesAndInvoices() {
        java.util.Random rnd = new java.util.Random(20261207L);
        List<String> allCodes = List.of("23", "8", "5", "0");
        for (int c = 0; c < 50_000; c++) {
            List<String> codes = allCodes.stream().filter(x -> rnd.nextInt(3) > 0).toList();
            if (codes.isEmpty()) {
                codes = List.of(allCodes.get(rnd.nextInt(4)));
            }
            Map<String, BigDecimal> orderGross = new LinkedHashMap<>();
            for (String code : codes) {
                orderGross.put(code, amount(rnd));
            }
            Map<String, AdvanceRemainder> ledger = new LinkedHashMap<>();
            Map<String, BigDecimal> partGross = new java.util.HashMap<>();
            int advances = 1 + rnd.nextInt(3);
            for (int a = 0; a < advances; a++) {
                UUID id = new UUID(0, a + 1);
                for (RatePart p : AdvanceMath.split(amount(rnd), orderGross)) {
                    ledger.put(id + "/" + p.vatCode(), remainder(id, T1.plusSeconds(a), p.vatCode(), p.gross()));
                    partGross.put(id + "/" + p.vatCode(), p.gross());
                }
            }
            Map<String, BigDecimal> taken = new java.util.HashMap<>();
            int invoices = 1 + rnd.nextInt(5);
            for (int i = 0; i <= invoices; i++) {
                boolean last = i == invoices; // a final large invoice consumes everything that is left
                List<RateTotal> totals = new java.util.ArrayList<>();
                for (String code : codes) {
                    if (last || rnd.nextInt(4) > 0) {
                        totals.add(invoiceAt(code, (last ? new BigDecimal("1000000.00") : amount(rnd)).toPlainString()));
                    }
                }
                List<AdvanceRemainder> open = ledger.values().stream().filter(r -> r.gross().signum() > 0).toList();
                // remainders are gross-only: a drifted net/VAT on the way in must not change anything
                List<AdvanceRemainder> drifted = open.stream().map(r -> {
                    BigDecimal shift = BigDecimal.valueOf(rnd.nextInt(5) - 2, 2);
                    return new AdvanceRemainder(r.advanceInvoiceId(), r.issuedAt(), r.vatCode(), r.gross(),
                            r.net().add(shift), r.vat().subtract(shift));
                }).toList();
                Settlement s = AdvanceMath.settle(drifted, totals);
                String ctx = "case " + c + " invoice " + i;
                assertThat(s.due()).as(ctx).hasSize(totals.size());
                BigDecimal sumNet = BigDecimal.ZERO;
                BigDecimal sumVat = BigDecimal.ZERO;
                for (RateTotal t : totals) {
                    String code = t.vatCode();
                    RateTotal due = s.due().stream().filter(d -> d.vatCode().equals(code)).findFirst().orElseThrow();
                    sumNet = sumNet.add(due.net());
                    sumVat = sumVat.add(due.vat());
                    // A
                    assertThat(due.net().signum()).as(ctx + " due net " + due).isNotNegative();
                    assertThat(due.vat().signum()).as(ctx + " due vat " + due).isNotNegative();
                    assertThat(due.net().add(due.vat())).as(ctx).isEqualByComparingTo(due.gross());
                    if (due.gross().signum() == 0) {
                        assertThat(due.net().signum()).as(ctx).isZero();
                        assertThat(due.vat().signum()).as(ctx).isZero();
                    }
                    assertThat(due.net()).as(ctx).isLessThanOrEqualTo(t.net());
                    assertThat(due.vat()).as(ctx).isLessThanOrEqualTo(t.vat());
                    // C (per invoice and code)
                    BigDecimal r = open.stream().filter(x -> x.vatCode().equals(code)).map(AdvanceRemainder::gross)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
                    List<Deduction> rows = s.deductions().stream().filter(d -> d.vatCode().equals(code)).toList();
                    assertThat(sum(rows, Deduction::gross)).as(ctx).isEqualByComparingTo(t.gross().min(r));
                    assertThat(sum(rows, Deduction::net)).as(ctx).isEqualByComparingTo(t.net().subtract(due.net()));
                    assertThat(sum(rows, Deduction::vat)).as(ctx).isEqualByComparingTo(t.vat().subtract(due.vat()));
                }
                // D
                assertThat(s.dueNet()).as(ctx).isEqualByComparingTo(sumNet);
                assertThat(s.dueVat()).as(ctx).isEqualByComparingTo(sumVat);
                for (Deduction d : s.deductions()) {
                    // B
                    assertThat(d.gross().signum()).as(ctx).isPositive();
                    assertThat(d.net().signum()).as(ctx + " row " + d).isNotNegative();
                    assertThat(d.net()).as(ctx + " row " + d).isLessThanOrEqualTo(d.gross());
                    assertThat(d.vat()).as(ctx).isEqualByComparingTo(d.gross().subtract(d.net()));
                    String key = d.advanceInvoiceId() + "/" + d.vatCode();
                    AdvanceRemainder r = ledger.get(key);
                    assertThat(d.gross()).as(ctx).isLessThanOrEqualTo(r.gross());
                    ledger.put(key, minus(r, d));
                    taken.merge(key, d.gross(), BigDecimal::add);
                }
            }
            for (Map.Entry<String, BigDecimal> e : partGross.entrySet()) {
                assertThat(taken.getOrDefault(e.getKey(), BigDecimal.ZERO)).as("case " + c + " part " + e.getKey())
                        .isEqualByComparingTo(e.getValue());
            }
        }
    }

    private static BigDecimal sum(List<Deduction> rows, java.util.function.Function<Deduction, BigDecimal> f) {
        return rows.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Weighted toward small amounts: 40 % under 1 PLN, 30 % under 10 PLN, 30 % up to 20 000 PLN. */
    private static BigDecimal amount(java.util.Random rnd) {
        int bucket = rnd.nextInt(10);
        if (bucket < 4) {
            return cents(rnd, 1, 100);
        }
        return bucket < 7 ? cents(rnd, 1, 1_000) : cents(rnd, 1, 2_000_001);
    }

    /** A random amount in [fromCents, toCents) grosze. */
    private static BigDecimal cents(java.util.Random rnd, int fromCents, int toCents) {
        return BigDecimal.valueOf(fromCents + (long) rnd.nextInt(toCents - fromCents), 2);
    }
}
