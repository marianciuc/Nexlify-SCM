package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

/**
 * Pure payment state of an invoice (spec §5.2): which invoices are settlement items, what is payable, settled and
 * open, the derived status and the days overdue. Amounts are compared with {@code signum}/{@code compareTo} only.
 */
public final class InvoiceSettlementState {

    private InvoiceSettlementState() {
    }

    /** Direct and advance invoices that are not cancelled; everything else is outside settlements. */
    public static boolean isItem(Invoice inv) {
        return (inv.getKind() == InvoiceKind.DIRECT || inv.getKind() == InvoiceKind.ADVANCE)
                && inv.getStatus() != InvoiceStatus.CANCELLED;
    }

    /** gross − credited; negative when corrections exceed the invoice. */
    public static BigDecimal payable(Invoice inv) {
        return Amounts.scale(inv.getGross().subtract(inv.getCredited() == null ? Amounts.ZERO : inv.getCredited()));
    }

    public static BigDecimal settled(Invoice inv) {
        return Amounts.scale(inv.getSettled());
    }

    /** payable − settled: positive is owed to us, negative is owed to the buyer. */
    public static BigDecimal open(Invoice inv) {
        return payable(inv).subtract(settled(inv));
    }

    public static InvoicePaymentStatus status(Invoice inv) {
        return status(isItem(inv), payable(inv), settled(inv));
    }

    /** The §5.2 rule; also used for supplier invoices. */
    public static InvoicePaymentStatus status(boolean item, BigDecimal payable, BigDecimal settled) {
        if (!item) {
            return InvoicePaymentStatus.NOT_APPLICABLE;
        }
        BigDecimal open = payable.subtract(settled);
        if (open.signum() == 0) {
            return InvoicePaymentStatus.PAID;
        }
        if (payable.signum() > 0) {
            return settled.signum() == 0 ? InvoicePaymentStatus.UNPAID : InvoicePaymentStatus.PARTIALLY_PAID;
        }
        // payable <= 0: money is owed back only while open < 0; open > 0 here means settled below payable (invalid data)
        return open.signum() < 0 ? InvoicePaymentStatus.TO_REFUND : InvoicePaymentStatus.PARTIALLY_PAID;
    }

    /** The due day in Warsaw, or null for an invoice without one. */
    public static LocalDate dueDate(Invoice inv) {
        return inv.getDueAt() == null ? null : inv.getDueAt().atZone(NexlifyTime.ZONE).toLocalDate();
    }

    /** Null for non-items and advances (they never age); 0 when not overdue; else today − due. */
    public static Integer daysOverdue(Invoice inv, LocalDate today) {
        if (!isItem(inv) || inv.getKind() == InvoiceKind.ADVANCE) {
            return null;
        }
        LocalDate due = dueDate(inv);
        if (due == null || open(inv).signum() <= 0) {
            return 0;
        }
        return overdueDays(due, today);
    }

    /** {@code max(0, today − due)}. */
    public static int overdueDays(LocalDate due, LocalDate today) {
        return (int) Math.max(0, ChronoUnit.DAYS.between(due, today));
    }
}
