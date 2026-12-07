package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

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
}
