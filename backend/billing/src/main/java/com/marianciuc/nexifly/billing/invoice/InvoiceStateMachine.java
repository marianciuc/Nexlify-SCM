package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.commons.error.ConflictException;

/**
 * Invoice FSM (vault 11 §3). Pure: no I/O, used by the services and unit-tested on its own.
 *
 * <pre>
 * ISSUED → PARTIALLY_PAID | PAID | OVERDUE | CANCELLED | CORRECTED
 * PARTIALLY_PAID → PAID | OVERDUE | CORRECTED
 * OVERDUE → PARTIALLY_PAID (still overdue is kept as OVERDUE) | PAID | CORRECTED
 * PAID → CORRECTED (100 % credit note); a partial credit note keeps PAID
 * CANCELLED, CORRECTED: terminal
 * </pre>
 */
public final class InvoiceStateMachine {

    private static final Map<InvoiceStatus, Set<InvoiceStatus>> ALLOWED = Map.of(
            InvoiceStatus.ISSUED, EnumSet.of(InvoiceStatus.PARTIALLY_PAID, InvoiceStatus.PAID, InvoiceStatus.OVERDUE,
                    InvoiceStatus.CANCELLED, InvoiceStatus.CORRECTED),
            InvoiceStatus.PARTIALLY_PAID, EnumSet.of(InvoiceStatus.PAID, InvoiceStatus.OVERDUE, InvoiceStatus.CORRECTED),
            InvoiceStatus.OVERDUE, EnumSet.of(InvoiceStatus.PAID, InvoiceStatus.CORRECTED),
            InvoiceStatus.PAID, EnumSet.of(InvoiceStatus.CORRECTED),
            InvoiceStatus.CANCELLED, EnumSet.noneOf(InvoiceStatus.class),
            InvoiceStatus.CORRECTED, EnumSet.noneOf(InvoiceStatus.class));

    private InvoiceStateMachine() {
    }

    public static boolean canTransition(InvoiceStatus from, InvoiceStatus to) {
        return from == to || ALLOWED.get(from).contains(to);
    }

    public static InvoiceStatus transition(InvoiceStatus from, InvoiceStatus to) {
        if (!canTransition(from, to)) {
            throw new ConflictException(BillingErrors.INVOICE_INVALID_TRANSITION, from + " → " + to);
        }
        return to;
    }

    /**
     * Status after money arrived. {@code payable} = gross − credited. A payment on an OVERDUE invoice that does not
     * clear it keeps OVERDUE.
     */
    public static InvoiceStatus afterPayment(InvoiceStatus current, BigDecimal paid, BigDecimal payable) {
        if (current.isTerminal() || current == InvoiceStatus.PAID) {
            throw new ConflictException(BillingErrors.INVOICE_NOT_PAYABLE, "Invoice is " + current);
        }
        InvoiceStatus target = paid.compareTo(payable) >= 0 ? InvoiceStatus.PAID
                : current == InvoiceStatus.OVERDUE ? InvoiceStatus.OVERDUE
                : paid.signum() > 0 ? InvoiceStatus.PARTIALLY_PAID : current;
        return transition(current, target);
    }

    /** Status after a credit note: a 100 % correction makes the invoice CORRECTED, a partial one keeps the status. */
    public static InvoiceStatus afterCredit(InvoiceStatus current, BigDecimal credited, BigDecimal gross, BigDecimal paid) {
        if (current == InvoiceStatus.CANCELLED || current == InvoiceStatus.CORRECTED) {
            throw new ConflictException(BillingErrors.INVOICE_INVALID_TRANSITION, "Invoice is " + current);
        }
        if (credited.compareTo(gross) >= 0) {
            return transition(current, InvoiceStatus.CORRECTED);
        }
        if (current.isOpen() && paid.signum() > 0 && paid.compareTo(gross.subtract(credited)) >= 0) {
            return transition(current, InvoiceStatus.PAID);
        }
        return current;
    }

    /** Daily overdue job: only open, unpaid-in-full invoices. */
    public static boolean becomesOverdue(InvoiceStatus current) {
        return current == InvoiceStatus.ISSUED || current == InvoiceStatus.PARTIALLY_PAID;
    }
}
