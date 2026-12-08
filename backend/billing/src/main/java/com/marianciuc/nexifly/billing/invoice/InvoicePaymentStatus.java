package com.marianciuc.nexifly.billing.invoice;

/** Derived payment state of a settlement item (never stored); see {@link InvoiceSettlementState}. */
public enum InvoicePaymentStatus {
    NOT_APPLICABLE, UNPAID, PARTIALLY_PAID, PAID, TO_REFUND
}
