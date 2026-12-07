package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.DirectCorrectionService.Cut;
import com.marianciuc.nexifly.billing.invoice.DocumentNumbers;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import org.junit.jupiter.api.Test;

/** Issue order of corrections (by number) and the postable reductions of a correction proposal. */
class CorrectionOrderAndCutTest {

    private static Invoice correction(String number, Instant issuedAt) {
        Invoice inv = new Invoice();
        inv.setId(UUID.randomUUID());
        inv.setNumber(number);
        inv.setIssuedAt(issuedAt);
        return inv;
    }

    private static InvoiceLine line(String quantity, int base) {
        InvoiceLine l = new InvoiceLine();
        l.setId(UUID.randomUUID());
        l.setQuantity(new BigDecimal(quantity));
        l.setBaseQuantity(base);
        return l;
    }

    @Test
    void realNumbersSortAsTextAcrossMonthsAndYears() {
        List<String> numbers = List.of(
                DocumentNumbers.format("FK", YearMonth.of(2026, 9), 99999),
                DocumentNumbers.format("FK", YearMonth.of(2026, 10), 1),
                DocumentNumbers.format("FK", YearMonth.of(2026, 12), 2),
                DocumentNumbers.format("FK", YearMonth.of(2026, 12), 10),
                DocumentNumbers.format("FK", YearMonth.of(2027, 1), 1));
        assertThat(numbers).isSorted();
    }

    @Test
    void numberDecidesOverABackwardClockStep() {
        Instant now = Instant.parse("2026-12-07T10:00:00Z");
        Invoice first = correction("FK/2026/12/00001", now);
        Invoice second = correction("FK/2026/12/00002", now.minusSeconds(60)); // the clock went back
        assertThat(CorrectionStates.ISSUE_ORDER.compare(first, second)).isNegative();
        assertThat(CorrectionStates.ISSUE_ORDER.compare(first, correction("FK/2026/12/00001", now.plusSeconds(1))))
                .isNegative();
    }

    @Test
    void cartonLineIsCutInWholeCartons() {
        InvoiceLine cartons = line("2", 24); // 12 pcs a carton
        Cut cut = DirectCorrectionService.cut(cartons, cartons, 5);
        assertThat(cut.quantity()).isEqualByComparingTo("1");
        assertThat(cut.base()).isEqualTo(12);
        assertThat(DirectCorrectionService.cut(cartons, cartons, 13).quantity()).isEqualByComparingTo("0");
        assertThat(DirectCorrectionService.cut(cartons, cartons, 24).base()).isEqualTo(24);
    }

    @Test
    void baseUnitLineIsCutExactly() {
        InvoiceLine pieces = line("10", 10);
        Cut cut = DirectCorrectionService.cut(pieces, pieces, 4);
        assertThat(cut.quantity()).isEqualByComparingTo("6");
        assertThat(cut.base()).isEqualTo(4);
    }

    @Test
    void unitsThatAreNotWholeBaseUnitsAreSkippedDownwards() {
        // 3 units = 10 base: only 0 and 3 units map to whole base units
        InvoiceLine odd = line("3", 10);
        Cut cut = DirectCorrectionService.cut(odd, odd, 1);
        assertThat(cut.quantity()).isEqualByComparingTo("0");
        assertThat(cut.base()).isEqualTo(10);
        // 6 units = 10 base after a correction to 3 (5 base): 1 base off → 0 units
        InvoiceLine six = line("6", 10);
        Cut half = DirectCorrectionService.cut(six, line("3", 5), 1);
        assertThat(half.quantity()).isEqualByComparingTo("0");
        assertThat(half.base()).isEqualTo(5);
    }
}
