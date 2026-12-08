package com.marianciuc.nexifly.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.Test;

class InvoiceSettlementStateTest {

    static Invoice invoice(InvoiceKind kind, String gross, String credited, String settled) {
        Invoice inv = new Invoice();
        inv.setKind(kind);
        inv.setStatus(InvoiceStatus.ISSUED);
        inv.setGross(new BigDecimal(gross));
        inv.setCredited(new BigDecimal(credited));
        inv.setSettled(new BigDecimal(settled));
        return inv;
    }

    static Invoice due(InvoiceKind kind, String open, LocalDate dueDay) {
        Invoice inv = invoice(kind, open, "0.00", "0.00");
        inv.setDueAt(dueDay.atStartOfDay(NexlifyTime.ZONE).toInstant());
        return inv;
    }

    @Test
    void statusUnpaidPartiallyPaidPaid() {
        assertThat(InvoiceSettlementState.status(invoice(InvoiceKind.DIRECT, "615.00", "0.00", "0.00")))
                .isEqualTo(InvoicePaymentStatus.UNPAID);
        assertThat(InvoiceSettlementState.status(invoice(InvoiceKind.DIRECT, "615.00", "0.00", "400.00")))
                .isEqualTo(InvoicePaymentStatus.PARTIALLY_PAID);
        assertThat(InvoiceSettlementState.status(invoice(InvoiceKind.DIRECT, "615.00", "0.00", "615.00")))
                .isEqualTo(InvoicePaymentStatus.PAID);
        assertThat(InvoiceSettlementState.open(invoice(InvoiceKind.ADVANCE, "615.00", "0.00", "400.00")))
                .isEqualByComparingTo("215.00");
    }

    @Test
    void zeroPayableIsPaid() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "100.00", "100.00", "0.00");
        assertThat(InvoiceSettlementState.payable(inv)).isEqualByComparingTo("0");
        assertThat(InvoiceSettlementState.status(inv)).isEqualTo(InvoicePaymentStatus.PAID);
    }

    @Test
    void negativePayableWithOpenIsToRefund() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "100.00", "130.00", "0.00");
        assertThat(InvoiceSettlementState.open(inv)).isEqualByComparingTo("-30.00");
        assertThat(InvoiceSettlementState.status(inv)).isEqualTo(InvoicePaymentStatus.TO_REFUND);
        Invoice refunded = invoice(InvoiceKind.DIRECT, "100.00", "130.00", "-30.00");
        assertThat(InvoiceSettlementState.status(refunded)).isEqualTo(InvoicePaymentStatus.PAID);
    }

    @Test
    void toRefundOnlyWhenOpenIsNegative() {
        assertThat(InvoiceSettlementState.status(true, new BigDecimal("-30.00"), new BigDecimal("-10.00")))
                .isEqualTo(InvoicePaymentStatus.TO_REFUND);
        // settled below payable (invalid data) is never "to refund"
        assertThat(InvoiceSettlementState.status(true, new BigDecimal("-30.00"), new BigDecimal("-40.00")))
                .isEqualTo(InvoicePaymentStatus.PARTIALLY_PAID);
        assertThat(InvoiceSettlementState.status(true, BigDecimal.ZERO, new BigDecimal("-5.00")))
                .isEqualTo(InvoicePaymentStatus.PARTIALLY_PAID);
    }

    @Test
    void proformaCorrectionCancelledAndMarketplaceAreNotApplicable() {
        for (InvoiceKind kind : new InvoiceKind[] {InvoiceKind.PROFORMA, InvoiceKind.DIRECT_CORRECTION, InvoiceKind.GOODS,
                InvoiceKind.TRANSPORT, InvoiceKind.COMMISSION, InvoiceKind.CORRECTION}) {
            Invoice inv = invoice(kind, "100.00", "0.00", "0.00");
            assertThat(InvoiceSettlementState.isItem(inv)).as(kind.name()).isFalse();
            assertThat(InvoiceSettlementState.status(inv)).as(kind.name()).isEqualTo(InvoicePaymentStatus.NOT_APPLICABLE);
        }
        Invoice cancelled = invoice(InvoiceKind.DIRECT, "100.00", "0.00", "0.00");
        cancelled.setStatus(InvoiceStatus.CANCELLED);
        assertThat(InvoiceSettlementState.isItem(cancelled)).isFalse();
        assertThat(InvoiceSettlementState.status(cancelled)).isEqualTo(InvoicePaymentStatus.NOT_APPLICABLE);
        assertThat(InvoiceSettlementState.daysOverdue(cancelled, LocalDate.of(2030, 1, 1))).isNull();
    }

    @Test
    void dueDayIsNotOverdueNextDayIsOne() {
        LocalDate dueDay = LocalDate.of(2026, 3, 10);
        Invoice inv = due(InvoiceKind.DIRECT, "100.00", dueDay);
        assertThat(InvoiceSettlementState.daysOverdue(inv, dueDay)).isZero();
        assertThat(InvoiceSettlementState.daysOverdue(inv, dueDay.plusDays(1))).isEqualTo(1);
        assertThat(InvoiceSettlementState.daysOverdue(inv, dueDay.minusDays(5))).isZero();
        inv.setSettled(new BigDecimal("100.00"));
        assertThat(InvoiceSettlementState.daysOverdue(inv, dueDay.plusDays(30))).isZero();
        assertThat(InvoiceSettlementState.overdueDays(dueDay, dueDay.plusDays(40))).isEqualTo(40);
        assertThat(InvoiceSettlementState.overdueDays(dueDay, dueDay.minusDays(1))).isZero();
    }

    @Test
    void invoiceWithoutDueDateIsNeverOverdue() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "100.00", "0.00", "0.00");
        assertThat(InvoiceSettlementState.dueDate(inv)).isNull();
        assertThat(InvoiceSettlementState.daysOverdue(inv, LocalDate.of(2030, 1, 1))).isZero();
    }

    @Test
    void advanceNeverAges() {
        LocalDate today = LocalDate.of(2026, 3, 10);
        Invoice inv = due(InvoiceKind.ADVANCE, "100.00", today.minusDays(1));
        assertThat(InvoiceSettlementState.open(inv)).isPositive();
        assertThat(InvoiceSettlementState.daysOverdue(inv, today)).isNull();
    }

    @Test
    void dueAtStoredAsWarsawMidnightAcrossDst() {
        for (LocalDate day : new LocalDate[] {LocalDate.of(2026, 3, 29), LocalDate.of(2026, 10, 25)}) {
            Invoice inv = due(InvoiceKind.DIRECT, "10.00", day);
            assertThat(InvoiceSettlementState.dueDate(inv)).isEqualTo(day);
        }
        Invoice late = invoice(InvoiceKind.DIRECT, "10.00", "0.00", "0.00");
        late.setDueAt(LocalDateTime.of(2026, 3, 10, 23, 30).atZone(NexlifyTime.ZONE).toInstant());
        assertThat(InvoiceSettlementState.dueDate(late)).isEqualTo(LocalDate.of(2026, 3, 10));
    }

    @Test
    void comparisonsIgnoreScale() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "615.00", "0.00", "0.00");
        inv.setSettled(new BigDecimal("615"));
        assertThat(InvoiceSettlementState.status(inv)).isEqualTo(InvoicePaymentStatus.PAID);
        assertThat(InvoiceSettlementState.status(true, new BigDecimal("10"), new BigDecimal("10.00")))
                .isEqualTo(InvoicePaymentStatus.PAID);
        assertThat(InvoiceSettlementState.status(false, new BigDecimal("10"), BigDecimal.ZERO))
                .isEqualTo(InvoicePaymentStatus.NOT_APPLICABLE);
    }
}
