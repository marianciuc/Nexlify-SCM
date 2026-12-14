package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import com.marianciuc.nexifly.billing.direct.CorrectionMath.CorrectedLine;
import com.marianciuc.nexifly.billing.direct.CorrectionMath.LineState;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;
import org.junit.jupiter.api.Test;

/** Line-level corrections (plan decision 5). */
class CorrectionMathTest {

    private static LineState state(String qty, String price, String code, String net) {
        return new LineState(new BigDecimal(qty), new BigDecimal(price), code, net == null ? null : new BigDecimal(net));
    }

    private static RateTotal only(List<RateTotal> deltas) {
        assertThat(deltas).hasSize(1);
        return deltas.getFirst();
    }

    @Test
    void returnOfTwoKeepsPriceAndScalesNet() {
        CorrectedLine c = CorrectionMath.correct(state("5", "10.0000", "23", "50.00"), state("3", "10.0000", "23", null));

        assertThat(c.after().net()).isEqualByComparingTo("30.00");
        RateTotal d = only(CorrectionMath.deltas(List.of(c)));
        assertThat(d.vatCode()).isEqualTo("23");
        assertThat(d.net()).isEqualByComparingTo("-20.00");
        assertThat(d.vat()).isEqualByComparingTo("-4.60");
        assertThat(d.gross()).isEqualByComparingTo("-24.60");
    }

    @Test
    void priceErrorRecomputesNet() {
        CorrectedLine c = CorrectionMath.correct(state("5", "10.0000", "23", "50.00"), state("5", "9.5000", "23", null));

        assertThat(c.after().net()).isEqualByComparingTo("47.50");
        RateTotal d = only(CorrectionMath.deltas(List.of(c)));
        assertThat(d.net()).isEqualByComparingTo("-2.50");
        assertThat(d.vat()).isEqualByComparingTo("-0.57"); // 10.93 − 11.50
    }

    @Test
    void zeroAllZeroesEveryLine() {
        List<CorrectedLine> lines = List.of(
                CorrectionMath.correct(state("3", "10.0000", "23", "30.00"), state("0", "10.0000", "23", null)),
                CorrectionMath.correct(state("2", "10.0000", "23", "20.00"), state("0", "10.0000", "23", null)));

        assertThat(lines).allSatisfy(l -> assertThat(l.after().net()).isEqualByComparingTo("0.00"));
        RateTotal d = only(CorrectionMath.deltas(lines));
        assertThat(d.net()).isEqualByComparingTo("-50.00");
        assertThat(d.vat()).isEqualByComparingTo("-11.50");
    }

    @Test
    void secondCorrectionStartsFromStateAfterFirst() {
        CorrectedLine first = CorrectionMath.correct(state("5", "10.0000", "23", "50.00"), state("3", "10.0000", "23", null));
        CorrectedLine second = CorrectionMath.correct(first.after(), state("1", "10.0000", "23", null));

        assertThat(second.before().net()).isEqualByComparingTo("30.00");
        assertThat(second.after().net()).isEqualByComparingTo("10.00");
        assertThat(only(CorrectionMath.deltas(List.of(second))).net()).isEqualByComparingTo("-20.00");
    }

    @Test
    void vatCodeChangeMovesAmountBetweenRates() {
        CorrectedLine c = CorrectionMath.correct(state("5", "10.0000", "23", "50.00"), state("5", "10.0000", "8", null));

        assertThat(c.after().net()).isEqualByComparingTo("50.00");
        List<RateTotal> d = CorrectionMath.deltas(List.of(c));
        assertThat(d).extracting(RateTotal::vatCode).containsExactly("23", "8");
        assertThat(d.get(0).net()).isEqualByComparingTo("-50.00");
        assertThat(d.get(0).vat()).isEqualByComparingTo("-11.50");
        assertThat(d.get(1).net()).isEqualByComparingTo("50.00");
        assertThat(d.get(1).vat()).isEqualByComparingTo("4.00");
    }

    @Test
    void oddGroszLineKeepsItsPennies() {
        // a cumulative share: 1 pc of a 10.01 line of 3 pcs is 3.34, not 1 × 3.3367
        CorrectedLine c = CorrectionMath.correct(state("1", "3.3367", "23", "3.34"), state("0", "3.3367", "23", null));

        assertThat(only(CorrectionMath.deltas(List.of(c))).net()).isEqualByComparingTo("-3.34");
        // a VAT-code change alone keeps the line's net (the net does not depend on the rate)
        CorrectedLine recoded = CorrectionMath.correct(state("1", "3.3367", "23", "3.34"), state("1", "3.3367", "8", null));
        assertThat(recoded.after().net()).isEqualByComparingTo("3.34");
    }

    @Test
    void ratioKeepsGroszeAndHalfEven() {
        // 3 of 6 from 10.05: 5.025 → 5.02 (HALF_EVEN)
        assertThat(CorrectionMath.correct(state("6", "1.6750", "23", "10.05"), state("3", "1.6750", "23", null))
                .after().net()).isEqualByComparingTo("5.02");
        // a price change with a quantity change: qty × price
        assertThat(CorrectionMath.correct(state("6", "1.6750", "23", "10.05"), state("2", "2.0050", "23", null))
                .after().net()).isEqualByComparingTo("4.01");
        // zero-quantity before: nothing to scale
        assertThat(CorrectionMath.correct(state("0", "1.0000", "23", "0.00"), state("0", "1.0000", "23", null))
                .after().net()).isEqualByComparingTo("0.00");
    }

    @Test
    void unchangedLineIsNotAChange() {
        CorrectedLine same = CorrectionMath.correct(state("5", "10.0000", "23", "50.00"), state("5", "10.0000", "23", null));
        assertThat(CorrectionMath.changed(same)).isFalse();
        assertThat(CorrectionMath.changed(CorrectionMath.correct(state("5", "10.0000", "23", "50.00"),
                state("5", "10.0000", "8", null)))).isTrue();
        assertThat(CorrectionMath.changed(CorrectionMath.correct(state("5", "10.0000", "23", "50.00"),
                state("4", "10.0000", "23", null)))).isTrue();
        // a price that only differs in trailing zeros is the same price
        assertThat(CorrectionMath.changed(CorrectionMath.correct(state("5", "10.0000", "23", "50.00"),
                state("5", "10.00", "23", null)))).isFalse();
    }

    @Test
    void priceOnlyChangeOfAZeroedLineIsNotAChange() {
        // quantity 0 before and after, nets equal (0.00): nothing to correct whatever the price or code does
        assertThat(CorrectionMath.changed(CorrectionMath.correct(state("0", "10.0000", "23", "0.00"),
                state("0", "12.0000", "23", null)))).isFalse();
        assertThat(CorrectionMath.changed(CorrectionMath.correct(state("0", "10.0000", "23", "0.00"),
                state("0", "10.0000", "8", null)))).isFalse();
        // zeroing a line that still has quantity is a change
        assertThat(CorrectionMath.changed(CorrectionMath.correct(state("2", "10.0000", "23", "20.00"),
                state("0", "10.0000", "23", null)))).isTrue();
    }

    @Test
    void zwAndNpCarryNoVat() {
        CorrectedLine c = CorrectionMath.correct(state("2", "10.0000", "ZW", "20.00"), state("1", "10.0000", "ZW", null));
        RateTotal d = only(CorrectionMath.deltas(List.of(c)));
        assertThat(d.net()).isEqualByComparingTo("-10.00");
        assertThat(d.vat()).isEqualByComparingTo("0.00");
    }

    @Test
    void advanceDeltaTakesTheStoredVatAsBefore() {
        // advance part 694.92 gross = 564.98 net + 129.94 VAT (VAT out of the gross, not 23 % of the net)
        RateTotal zero = CorrectionMath.advanceDelta("23", new BigDecimal("564.98"), new BigDecimal("129.94"),
                new BigDecimal("0.00"));
        assertThat(zero.net()).isEqualByComparingTo("-564.98");
        assertThat(zero.vat()).isEqualByComparingTo("-129.94");
        assertThat(zero.gross()).isEqualByComparingTo("-694.92");

        RateTotal lower = CorrectionMath.advanceDelta("23", new BigDecimal("564.98"), new BigDecimal("129.94"),
                new BigDecimal("400.00"));
        assertThat(lower.net()).isEqualByComparingTo("-164.98");
        assertThat(lower.vat()).isEqualByComparingTo("-37.94"); // 92.00 − 129.94
        assertThat(lower.gross()).isEqualByComparingTo("-202.92");

        RateTotal same = CorrectionMath.advanceDelta("23", new BigDecimal("564.98"), new BigDecimal("129.94"),
                new BigDecimal("564.98"));
        assertThat(same.gross()).isEqualByComparingTo("0.00");
    }

    // ------------------------------------------------------------------------------------------ fix round 1

    @Test
    void twoSequentialPartialZeroingsReturnExactlyTheOriginalVat() {
        // A 10.02 + B 10.02 at 23 %: group VAT percentOf(20.04) = 4.61
        LineState a = state("1", "10.0200", "23", "10.02");
        LineState b = state("1", "10.0200", "23", "10.02");

        CorrectedLine zeroA = CorrectionMath.correct(a, state("0", "10.0200", "23", null));
        RateTotal c1 = only(CorrectionMath.deltas(List.of(zeroA), List.of(b)));
        assertThat(c1.net()).isEqualByComparingTo("-10.02");
        assertThat(c1.vat()).isEqualByComparingTo("-2.31"); // 2.30 − 4.61

        CorrectedLine zeroB = CorrectionMath.correct(b, state("0", "10.0200", "23", null));
        RateTotal c2 = only(CorrectionMath.deltas(List.of(zeroB), List.of(zeroA.after())));
        assertThat(c2.net()).isEqualByComparingTo("-10.02");
        assertThat(c2.vat()).isEqualByComparingTo("-2.30"); // 0.00 − 2.30
        assertThat(c1.vat().add(c2.vat())).isEqualByComparingTo("-4.61");
        assertThat(c1.gross().add(c2.gross())).isEqualByComparingTo("-24.65");
    }

    @Test
    void unchangedLinesOfOtherCodesDoNotMatter() {
        CorrectedLine c = CorrectionMath.correct(state("5", "10.0000", "23", "50.00"), state("3", "10.0000", "23", null));
        RateTotal d = only(CorrectionMath.deltas(List.of(c), List.of(state("1", "7.0000", "8", "7.00"))));
        assertThat(d.vat()).isEqualByComparingTo("-4.60");
    }

    @Test
    void advanceCorrectionsTelescopeOnTheStoredVat() {
        // part 694.92 = 564.98 + 129.94; down to 400.00 net (VAT 92.00), then to zero
        RateTotal first = CorrectionMath.advanceDelta("23", new BigDecimal("564.98"), new BigDecimal("129.94"),
                new BigDecimal("400.00"));
        RateTotal second = CorrectionMath.advanceDelta("23", new BigDecimal("400.00"), new BigDecimal("92.00"),
                new BigDecimal("0.00"));
        assertThat(first.net().add(second.net())).isEqualByComparingTo("-564.98");
        assertThat(first.vat().add(second.vat())).isEqualByComparingTo("-129.94");
        assertThat(first.gross().add(second.gross())).isEqualByComparingTo("-694.92");
    }

    /** Random multi-line, multi-rate invoices and random corrections ending in a full zeroing: Σ = −original per rate. */
    @Test
    void randomCorrectionSequencesTelescopeToTheOriginalPerRate() {
        Random rnd = new Random(20261207L);
        String[] codes = {"23", "8", "5", "0", "ZW"};
        for (int iter = 0; iter < 500; iter++) {
            List<LineState> lines = new ArrayList<>();
            Map<String, BigDecimal> originalNet = new HashMap<>();
            int n = 1 + rnd.nextInt(6);
            for (int i = 0; i < n; i++) {
                BigDecimal qty = BigDecimal.valueOf(1 + rnd.nextInt(20));
                BigDecimal price = BigDecimal.valueOf(1 + rnd.nextInt(200_000), 4);
                // a cumulative share may be a grosz off qty × price
                BigDecimal net = qty.multiply(price).setScale(2, RoundingMode.HALF_EVEN)
                        .add(BigDecimal.valueOf(rnd.nextInt(3) - 1, 2)).max(BigDecimal.ZERO.setScale(2));
                String code = codes[rnd.nextInt(codes.length)];
                lines.add(new LineState(qty, price, code, net));
                originalNet.merge(code, net, BigDecimal::add);
            }
            Map<String, BigDecimal> sumNet = new HashMap<>();
            Map<String, BigDecimal> sumVat = new HashMap<>();
            int steps = rnd.nextInt(5);
            for (int step = 0; step <= steps; step++) {
                boolean last = step == steps;
                List<CorrectedLine> corrected = new ArrayList<>();
                List<LineState> others = new ArrayList<>();
                List<Integer> touched = new ArrayList<>();
                for (int i = 0; i < lines.size(); i++) {
                    LineState now = lines.get(i);
                    if (!last && rnd.nextBoolean()) {
                        others.add(now);
                        continue;
                    }
                    LineState after = last
                            ? new LineState(BigDecimal.ZERO, now.unitPriceNet(), now.vatCode(), null)
                            : new LineState(BigDecimal.valueOf(rnd.nextInt(now.quantity().intValue() + 1)),
                                    rnd.nextInt(4) == 0 ? BigDecimal.valueOf(1 + rnd.nextInt(200_000), 4) : now.unitPriceNet(),
                                    rnd.nextInt(5) == 0 ? codes[rnd.nextInt(codes.length)] : now.vatCode(), null);
                    CorrectedLine c = CorrectionMath.correct(now, after);
                    if (CorrectionMath.changed(c)) {
                        corrected.add(c);
                        touched.add(i);
                    } else {
                        others.add(now);
                    }
                }
                if (corrected.isEmpty()) {
                    continue;
                }
                for (RateTotal t : CorrectionMath.deltas(corrected, others)) {
                    assertThat(t.gross()).isEqualByComparingTo(t.net().add(t.vat()));
                    sumNet.merge(t.vatCode(), t.net(), BigDecimal::add);
                    sumVat.merge(t.vatCode(), t.vat(), BigDecimal::add);
                }
                for (int k = 0; k < touched.size(); k++) {
                    lines.set(touched.get(k), corrected.get(k).after());
                }
            }
            for (String code : codes) {
                BigDecimal net = originalNet.getOrDefault(code, BigDecimal.ZERO);
                assertThat(sumNet.getOrDefault(code, BigDecimal.ZERO)).as("iter %d net %s", iter, code)
                        .isEqualByComparingTo(net.negate());
                assertThat(sumVat.getOrDefault(code, BigDecimal.ZERO)).as("iter %d VAT %s", iter, code)
                        .isEqualByComparingTo(DirectInvoiceMath.vatOf(net, code).negate());
            }
        }
    }
}
