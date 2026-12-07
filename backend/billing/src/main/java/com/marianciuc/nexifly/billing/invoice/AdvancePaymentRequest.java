package com.marianciuc.nexifly.billing.invoice;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ValidationException;

/**
 * The payment an advance invoice (ZAL) rests on (WS-4 spec §5.8.1), as {@code direct} hands it to
 * {@link InvoiceSettlementPort}: either an existing payment ({@code paymentId}; every other field null) or a new one
 * registered in the same transaction ({@code method}, {@code date}, {@code registerId} for CASH, {@code bankReference}
 * for a bank transfer, {@code acknowledgedWarnings}). Amounts are not part of it: a new payment is for the ZAL's gross.
 *
 * <p>{@link #INVALID} is declared here only: {@code direct} and {@code settlement} both throw it through
 * {@link #invalid(String)}.
 */
public record AdvancePaymentRequest(UUID paymentId, String method, LocalDate date, UUID registerId,
                                    String bankReference, List<String> acknowledgedWarnings) {

    /**
     * 422: the payment fields of an issue request do not fit (only on ADVANCE, never both, a known posted IN payment of
     * the buyer with enough unallocated money, {@code paidAt} equal to the payment date, valid new-payment fields).
     */
    public static final String INVALID = "INVOICE_ADVANCE_PAYMENT_INVALID";

    /** True when the payment is registered with the ZAL, false when an existing one is linked. */
    public boolean newPayment() {
        return paymentId == null;
    }

    public static ValidationException invalid(String detail) {
        return new ValidationException(INVALID, detail);
    }
}
