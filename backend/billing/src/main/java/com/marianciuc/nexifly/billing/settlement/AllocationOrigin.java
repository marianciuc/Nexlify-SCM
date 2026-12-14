package com.marianciuc.nexifly.billing.settlement;

/** Who or what created (or released) an allocation. */
public enum AllocationOrigin {
    USER, AUTO, ADVANCE_INVOICE, CORRECTION, INVOICE_CANCELLED, PAYMENT_CANCELLED, STORNO
}
