package com.marianciuc.nexifly.billing.invoice;

/** GOODS (seller → buyer), TRANSPORT (platform → buyer, or → seller for a transfer), COMMISSION (platform → seller), CORRECTION (faktura korygująca). */
public enum InvoiceKind {
    GOODS, TRANSPORT, COMMISSION, CORRECTION;

    /** Numbering series (vault 11 §5, 35 §4): FV for sales, FK for corrections, FK/COM for commission. */
    public String series() {
        return switch (this) {
            case GOODS, TRANSPORT -> "FV";
            case CORRECTION -> "FK";
            case COMMISSION -> "FK/COM";
        };
    }
}
