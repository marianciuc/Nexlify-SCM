package com.marianciuc.nexifly.billing.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import com.marianciuc.nexifly.billing.settlement.AllocationRules.OpenTarget;
import com.marianciuc.nexifly.billing.settlement.AllocationRules.Planned;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class AllocationRulesTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    /**
     * The §5.2 effect table: direction × target type × sign of open. {@code room} is the most the payment may put on
     * the target ({@code null} = the target does not accept this direction at all).
     */
    static Stream<Arguments> table() {
        return Stream.of(
                // sales invoice: IN pays what is owed to us, OUT refunds what we owe the buyer
                Arguments.of(AllocationTargetType.SALES_INVOICE, PaymentDirection.IN, "615.00", "200.00", "415.00", "1"),
                Arguments.of(AllocationTargetType.SALES_INVOICE, PaymentDirection.IN, "615.00", "615.00", null, "1"),
                Arguments.of(AllocationTargetType.SALES_INVOICE, PaymentDirection.IN, "-100.00", "0.00", null, "1"),
                Arguments.of(AllocationTargetType.SALES_INVOICE, PaymentDirection.OUT, "-100.00", "0.00", "100.00", "-1"),
                Arguments.of(AllocationTargetType.SALES_INVOICE, PaymentDirection.OUT, "369.00", "615.00", "246.00", "-1"),
                Arguments.of(AllocationTargetType.SALES_INVOICE, PaymentDirection.OUT, "615.00", "0.00", null, "-1"),
                // purchase invoice: mirrored
                Arguments.of(AllocationTargetType.PURCHASE_INVOICE, PaymentDirection.OUT, "500.00", "100.00", "400.00", "1"),
                Arguments.of(AllocationTargetType.PURCHASE_INVOICE, PaymentDirection.OUT, "500.00", "500.00", null, "1"),
                Arguments.of(AllocationTargetType.PURCHASE_INVOICE, PaymentDirection.IN, "-50.00", "0.00", "50.00", "-1"),
                Arguments.of(AllocationTargetType.PURCHASE_INVOICE, PaymentDirection.IN, "500.00", "0.00", null, "-1"));
    }

    @ParameterizedTest
    @MethodSource("table")
    void effectTable(AllocationTargetType type, PaymentDirection dir, String payable, String settled, String room,
                     String sign) {
        Optional<BigDecimal> r = AllocationRules.room(type, dir, d(payable), d(settled));
        if (room == null) {
            assertThat(r).as("wrong sign of open: the target does not accept this direction").isEmpty();
        } else {
            assertThat(r).hasValueSatisfying(v -> assertThat(v).isEqualByComparingTo(room));
            assertThat(AllocationRules.exceeds(d(room), r.get())).as("amount = room is allowed").isFalse();
            assertThat(AllocationRules.exceeds(d(room).add(d("0.01")), r.get())).as("room + 0.01 exceeds").isTrue();
            assertThat(AllocationRules.exceeds(d(room).subtract(d("0.01")), r.get())).as("less fits").isFalse();
        }
        assertThat(AllocationRules.settledDelta(type, dir, d("10.00"))).isEqualByComparingTo(d(sign).multiply(d("10.00")));
    }

    @Test
    void paymentTargetsAreOutsideTheInvoiceTable() {
        assertThat(AllocationRules.room(AllocationTargetType.PAYMENT, PaymentDirection.IN, d("1.00"), d("0.00"))).isEmpty();
        assertThatThrownBy(() -> AllocationRules.settledDelta(AllocationTargetType.PAYMENT, PaymentDirection.IN, d("1.00")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static OpenTarget target(String number, LocalDate due, LocalDate issued, String open) {
        return new OpenTarget(UUID.randomUUID(), number, due, issued, d(open));
    }

    @Test
    void fifoOrdersByDueThenIssueThenNumber() {
        LocalDate d1 = LocalDate.of(2026, 12, 1);
        OpenTarget lateDue = target("FV/1", d1.plusDays(30), d1, "100.00");
        OpenTarget earlyDueLateIssue = target("FV/4", d1.plusDays(7), d1.plusDays(2), "100.00");
        OpenTarget earlyDueEarlyIssueB = target("FV/3", d1.plusDays(7), d1, "100.00");
        OpenTarget earlyDueEarlyIssueA = target("FV/2", d1.plusDays(7), d1, "100.00");
        OpenTarget noDue = target("FV/0", null, d1.minusDays(9), "100.00");

        List<Planned> plan = AllocationRules.fifo(
                List.of(lateDue, noDue, earlyDueLateIssue, earlyDueEarlyIssueB, earlyDueEarlyIssueA), d("1000.00"));

        assertThat(plan).extracting(Planned::number).containsExactly("FV/2", "FV/3", "FV/4", "FV/1", "FV/0");
        assertThat(plan).allSatisfy(p -> assertThat(p.amount()).isEqualByComparingTo("100.00"));
        assertThat(plan.getFirst().targetId()).isEqualTo(earlyDueEarlyIssueA.id());
    }

    @Test
    void fifoLeavesRemainder() {
        LocalDate d1 = LocalDate.of(2026, 12, 1);
        List<OpenTarget> open = List.of(target("FV/1", d1, d1, "930.00"), target("FV/2", d1.plusDays(1), d1, "50.00"));

        assertThat(AllocationRules.fifo(open, d("1000.00"))).extracting(Planned::number, p -> p.amount().toPlainString())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("FV/1", "930.00"),
                        org.assertj.core.groups.Tuple.tuple("FV/2", "50.00"));
        // the amount runs out in the middle of the second item: it gets the rest, nothing after it is touched
        assertThat(AllocationRules.fifo(open, d("950.00"))).extracting(p -> p.amount().toPlainString())
                .containsExactly("930.00", "20.00");
        assertThat(AllocationRules.fifo(open, d("930.00"))).extracting(Planned::number).containsExactly("FV/1");
    }

    @Test
    void fifoIgnoresNonPositiveOpen() {
        LocalDate d1 = LocalDate.of(2026, 12, 1);
        List<OpenTarget> open = List.of(target("FV/1", d1, d1, "0.00"), target("FV/2", d1, d1, "-30.00"),
                target("FV/3", d1.plusDays(1), d1, "40.00"));

        assertThat(AllocationRules.fifo(open, d("100.00"))).extracting(Planned::number).containsExactly("FV/3");
        assertThat(AllocationRules.fifo(List.of(), d("100.00"))).isEmpty();
    }
}
