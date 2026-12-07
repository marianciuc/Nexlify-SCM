package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/** Warnings a payment raises and the user must acknowledge (spec §5.7.4); a warning never blocks a payment. */
public final class PaymentWarnings {

    /** Cash payment to or from a company (with a NIP) above the B2B cash limit. */
    public static final String CASH_LIMIT = "CASH_LIMIT";
    /** A target invoice is marked MPP but the payment is not a bank transfer. */
    public static final String SPLIT_PAYMENT = "SPLIT_PAYMENT";
    public static final Set<String> ALL = Set.of(CASH_LIMIT, SPLIT_PAYMENT);

    private PaymentWarnings() {
    }

    /**
     * {@code CASH_LIMIT}: CASH, the counterparty has a NIP, and the amount or the payable of any target invoice is
     * strictly above {@code cashLimit} ({@code null} = off). {@code SPLIT_PAYMENT}: a target is MPP and the method is
     * not {@code BANK_TRANSFER}. Sorted, so the stored text and the 422 property are stable.
     */
    public static SortedSet<String> of(PaymentMethod method, boolean counterpartyHasNip, BigDecimal amount,
                                       List<BigDecimal> targetPayables, boolean anyTargetSplitPayment,
                                       BigDecimal cashLimit) {
        SortedSet<String> out = new TreeSet<>();
        if (method == PaymentMethod.CASH && counterpartyHasNip && cashLimit != null
                && (amount.compareTo(cashLimit) > 0
                    || targetPayables.stream().anyMatch(p -> p.compareTo(cashLimit) > 0))) {
            out.add(CASH_LIMIT);
        }
        if (anyTargetSplitPayment && method != PaymentMethod.BANK_TRANSFER) {
            out.add(SPLIT_PAYMENT);
        }
        return Collections.unmodifiableSortedSet(out);
    }
}
