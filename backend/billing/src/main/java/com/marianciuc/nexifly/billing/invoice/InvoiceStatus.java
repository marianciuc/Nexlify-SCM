package com.marianciuc.nexifly.billing.invoice;

public enum InvoiceStatus {
    ISSUED, PARTIALLY_PAID, PAID, OVERDUE, CANCELLED, CORRECTED;

    public boolean isOpen() {
        return this == ISSUED || this == PARTIALLY_PAID || this == OVERDUE;
    }

    public boolean isTerminal() {
        return this == CANCELLED || this == CORRECTED;
    }
}
