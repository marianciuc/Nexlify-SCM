package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;

import com.marianciuc.nexifly.commons.error.ConflictException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.marianciuc.nexifly.billing.invoice.InvoiceStatus.CANCELLED;
import static com.marianciuc.nexifly.billing.invoice.InvoiceStatus.CORRECTED;
import static com.marianciuc.nexifly.billing.invoice.InvoiceStatus.ISSUED;
import static com.marianciuc.nexifly.billing.invoice.InvoiceStatus.OVERDUE;
import static com.marianciuc.nexifly.billing.invoice.InvoiceStatus.PAID;
import static com.marianciuc.nexifly.billing.invoice.InvoiceStatus.PARTIALLY_PAID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Invoice FSM (vault 11 §3) and T-BIL-02 at the domain level. */
class InvoiceStateMachineTest {

    private static final BigDecimal GROSS = new BigDecimal("5535.00");

    @Test
    void threePartialPaymentsEndPaid() {
        InvoiceStatus s = ISSUED;
        BigDecimal paid = BigDecimal.ZERO;
        for (String part : new String[]{"3000.00", "2000.00", "535.00"}) {
            paid = paid.add(new BigDecimal(part));
            s = InvoiceStateMachine.afterPayment(s, paid, GROSS);
        }
        assertThat(s).isEqualTo(PAID);
        assertThat(InvoiceStateMachine.afterPayment(ISSUED, new BigDecimal("3000.00"), GROSS)).isEqualTo(PARTIALLY_PAID);
    }

    @Test
    void paymentOnOverdueKeepsOverdueUntilSettled() {
        assertThat(InvoiceStateMachine.afterPayment(OVERDUE, new BigDecimal("100.00"), GROSS)).isEqualTo(OVERDUE);
        assertThat(InvoiceStateMachine.afterPayment(OVERDUE, GROSS, GROSS)).isEqualTo(PAID);
    }

    @ParameterizedTest
    @CsvSource({"PAID", "CANCELLED", "CORRECTED"})
    void noPaymentOnClosedInvoices(InvoiceStatus status) {
        assertThatThrownBy(() -> InvoiceStateMachine.afterPayment(status, GROSS, GROSS))
                .isInstanceOf(ConflictException.class)
                .hasFieldOrPropertyWithValue("code", "INVOICE_NOT_PAYABLE");
    }

    @ParameterizedTest
    @CsvSource({
            "ISSUED, PARTIALLY_PAID, true", "ISSUED, PAID, true", "ISSUED, OVERDUE, true", "ISSUED, CANCELLED, true",
            "PARTIALLY_PAID, PAID, true", "PARTIALLY_PAID, OVERDUE, true", "PARTIALLY_PAID, CANCELLED, false",
            "OVERDUE, PAID, true", "OVERDUE, CORRECTED, true", "OVERDUE, ISSUED, false",
            "PAID, CORRECTED, true", "PAID, ISSUED, false", "PAID, CANCELLED, false",
            "CANCELLED, ISSUED, false", "CANCELLED, PAID, false", "CORRECTED, PAID, false"})
    void transitions(InvoiceStatus from, InvoiceStatus to, boolean allowed) {
        assertThat(InvoiceStateMachine.canTransition(from, to)).isEqualTo(allowed);
        if (!allowed) {
            assertThatThrownBy(() -> InvoiceStateMachine.transition(from, to))
                    .isInstanceOf(ConflictException.class)
                    .hasFieldOrPropertyWithValue("code", "INVOICE_INVALID_TRANSITION");
        }
    }

    @Test
    void creditNotes() {
        // 100 % correction of a paid invoice → CORRECTED
        assertThat(InvoiceStateMachine.afterCredit(PAID, GROSS, GROSS, GROSS)).isEqualTo(CORRECTED);
        // partial correction keeps PAID
        assertThat(InvoiceStateMachine.afterCredit(PAID, new BigDecimal("94.71"), GROSS, GROSS)).isEqualTo(PAID);
        // a correction that covers the unpaid rest settles a partially paid invoice
        assertThat(InvoiceStateMachine.afterCredit(PARTIALLY_PAID, new BigDecimal("535.00"), GROSS, new BigDecimal("5000.00")))
                .isEqualTo(PAID);
        assertThat(InvoiceStateMachine.afterCredit(ISSUED, new BigDecimal("10.00"), GROSS, BigDecimal.ZERO)).isEqualTo(ISSUED);
        assertThatThrownBy(() -> InvoiceStateMachine.afterCredit(CANCELLED, GROSS, GROSS, BigDecimal.ZERO))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void overdueOnlyForOpenUnsettled() {
        assertThat(InvoiceStateMachine.becomesOverdue(ISSUED)).isTrue();
        assertThat(InvoiceStateMachine.becomesOverdue(PARTIALLY_PAID)).isTrue();
        assertThat(InvoiceStateMachine.becomesOverdue(PAID)).isFalse();
        assertThat(InvoiceStateMachine.becomesOverdue(OVERDUE)).isFalse();
        assertThat(InvoiceStateMachine.becomesOverdue(CANCELLED)).isFalse();
    }
}
