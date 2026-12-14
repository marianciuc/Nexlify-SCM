package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;
import java.util.List;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** T-BIL-01: VAT per rate, rounding, invoice sums. */
class InvoiceCalculatorTest {

    private static InvoiceCalculator.LineInput line(String qty, String price, int rate) {
        return new InvoiceCalculator.LineInput(null, "x", new BigDecimal(qty), "szt.", new BigDecimal(price),
                BigDecimal.valueOf(rate), null, null);
    }

    @Test
    void singleRateTotals() {
        InvoiceCalculator.Totals t = InvoiceCalculator.calculate(List.of(line("400", "21.90", 23), line("120", "34.50", 23)));
        assertThat(t.net()).isEqualByComparingTo("12900.00");
        assertThat(t.vat()).isEqualByComparingTo("2967.00");
        assertThat(t.gross()).isEqualByComparingTo("15867.00");
        assertThat(t.lines()).extracting(InvoiceCalculator.LineResult::net)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("8760.00"), new BigDecimal("4140.00"));
    }

    @Test
    void vatIsComputedPerRateOnTheSumOfNets() {
        // three lines of 0.05 at 23 %: per line VAT 0.01 each (0.0115 → 0.01) = 0.03, per rate 0.15 × 23 % = 0.03 (0.0345)
        // two lines 0.10 at 23 %: per line 0.02 + 0.02 = 0.04, per rate 0.20 × 23 % = 0.05 (0.046) → per-rate wins
        InvoiceCalculator.Totals t = InvoiceCalculator.calculate(List.of(line("1", "0.10", 23), line("1", "0.10", 23)));
        assertThat(t.lines()).extracting(InvoiceCalculator.LineResult::vat)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("0.02"), new BigDecimal("0.02"));
        assertThat(t.vat()).isEqualByComparingTo("0.05");
        assertThat(t.gross()).isEqualByComparingTo("0.25");
    }

    @Test
    void mixedRatesAreGroupedAndSummed() {
        InvoiceCalculator.Totals t = InvoiceCalculator.calculate(List.of(
                line("3", "10.00", 23), line("2", "9.99", 8), line("1", "4.35", 5), line("1", "100.00", 0)));
        assertThat(t.byRate()).hasSize(4);
        assertThat(t.byRate()).filteredOn(r -> r.rate().intValue() == 8).singleElement()
                .satisfies(r -> {
                    assertThat(r.net()).isEqualByComparingTo("19.98");
                    assertThat(r.vat()).isEqualByComparingTo("1.60"); // 1.5984
                });
        assertThat(t.byRate()).filteredOn(r -> r.rate().intValue() == 5).singleElement()
                .satisfies(r -> assertThat(r.vat()).isEqualByComparingTo("0.22")); // 0.2175 HALF_UP
        assertThat(t.net()).isEqualByComparingTo("154.33");
        assertThat(t.vat()).isEqualByComparingTo("8.72"); // 6.90 + 1.60 + 0.22 + 0
        assertThat(t.gross()).isEqualByComparingTo(t.net().add(t.vat()));
    }

    @Test
    void fractionalQuantitiesRoundLineNetToGrosze() {
        InvoiceCalculator.Totals t = InvoiceCalculator.calculate(List.of(line("2.345", "3.33", 23)));
        assertThat(t.net()).isEqualByComparingTo("7.81"); // 7.80885
    }

    @Test
    void unsupportedRateAndEmptyInvoiceAreRejected() {
        assertThatThrownBy(() -> InvoiceCalculator.calculate(List.of(line("1", "1.00", 22))))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> InvoiceCalculator.calculate(List.of())).isInstanceOf(BadRequestException.class);
    }

    @Test
    void netOfGross() {
        assertThat(InvoiceCalculator.netOfGross(new BigDecimal("94.71"), BigDecimal.valueOf(23))).isEqualByComparingTo("77.00");
        assertThat(InvoiceCalculator.netOfGross(new BigDecimal("50.00"), BigDecimal.valueOf(23))).isEqualByComparingTo("40.65");
    }
}
