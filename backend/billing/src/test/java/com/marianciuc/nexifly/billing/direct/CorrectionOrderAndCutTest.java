package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Random;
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
    void unitsThatAreNotWholeBaseUnitsGoDownToTheLargestPostableQuantity() {
        // 3 units = 10 base: postable quantities are multiples of 0.3; 2 units → 1.8 (6 base), 4 base off
        InvoiceLine odd = line("3", 10);
        Cut cut = DirectCorrectionService.cut(odd, odd, 1);
        assertThat(cut.quantity()).isEqualByComparingTo("1.8");
        assertThat(cut.base()).isEqualTo(4);
        // 6 units = 10 base, now 3 units (5 base): 1 base off → 2 units → 1.8 (3 base), 2 base off
        InvoiceLine six = line("6", 10);
        Cut half = DirectCorrectionService.cut(six, line("3", 5), 1);
        assertThat(half.quantity()).isEqualByComparingTo("1.8");
        assertThat(half.base()).isEqualTo(2);
    }

    // ------------------------------------------------------------------------------------------ fix round 2

    @Test
    void coprimeLineOfABillionUnitsIsCutInClosedForm() {
        // 999 999 937 units = 1 000 000 007 base (coprime): only 0 and the full quantity are whole base units
        InvoiceLine huge = line("999999937", 1_000_000_007);
        Cut cut = assertTimeoutPreemptively(Duration.ofSeconds(1), () -> DirectCorrectionService.cut(huge, huge, 1));
        assertThat(cut.quantity()).isEqualByComparingTo("0");
        assertThat(cut.base()).isEqualTo(1_000_000_007);
    }

    @Test
    void lineWithoutQuantityOrBaseIsLeftOut() {
        assertThat(DirectCorrectionService.cut(line("0", 10), line("0", 10), 1)).isNull();
        assertThat(DirectCorrectionService.cut(line("5", 0), line("5", 0), 1)).isNull();
    }

    /** The old definition, by stepping: the largest quantity ≤ q, in steps of 0.001, that is whole base units. */
    private static BigDecimal stepping(BigDecimal origQty, int origBase, BigDecimal nowQty, int curBase, int left) {
        BigDecimal b = BigDecimal.valueOf(origBase);
        if (left >= curBase) {
            return BigDecimal.ZERO;
        }
        if (origQty.compareTo(b) == 0) {
            return nowQty.subtract(BigDecimal.valueOf(left));
        }
        BigDecimal q = nowQty.subtract(BigDecimal.valueOf(left).multiply(origQty).divide(b, 0, RoundingMode.CEILING));
        // in thousandths, as longs (the test only uses small values)
        long qp = q.movePointRight(3).longValueExact();
        long bigQ = origQty.movePointRight(3).longValueExact();
        while (qp > 0 && (qp * origBase) % bigQ != 0) {
            qp--;
        }
        return qp > 0 ? BigDecimal.valueOf(qp, 3) : BigDecimal.ZERO;
    }

    @Test
    void closedFormEqualsSteppingAndIsAlwaysPostable() {
        Random rnd = new Random(42L);
        for (int i = 0; i < 500; i++) {
            BigDecimal q = BigDecimal.valueOf(1 + rnd.nextInt(rnd.nextBoolean() ? 12 : 12_000), rnd.nextBoolean() ? 0 : 3);
            int base = 1 + rnd.nextInt(200);
            int left = 1 + rnd.nextInt(base + 5);
            InvoiceLine l = line(q.toPlainString(), base);
            Cut cut = DirectCorrectionService.cut(l, l, left);

            assertThat(cut.quantity()).as("Q=%s B=%d left=%d", q, base, left)
                    .isEqualByComparingTo(stepping(q, base, q, base, left));
            BigDecimal b = BigDecimal.valueOf(base);
            assertThat(cut.quantity().signum()).isNotNegative();
            assertThat(cut.quantity()).isLessThanOrEqualTo(q);
            assertThat(cut.quantity().multiply(b).remainder(q).signum()).isZero(); // whole base units
            int kept = cut.quantity().multiply(b).divide(q, 0, RoundingMode.UNNECESSARY).intValueExact();
            assertThat(cut.base()).isEqualTo(base - kept).isGreaterThanOrEqualTo(Math.min(left, base));
        }
    }
}
