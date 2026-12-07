package com.marianciuc.nexifly.billing.invoice;

/**
 * GOODS (seller → buyer), TRANSPORT (platform → buyer, or → seller for a transfer), COMMISSION (platform → seller),
 * CORRECTION (faktura korygująca); and the invoices a company issues to its own customers from a sales order:
 * PROFORMA, ADVANCE (faktura zaliczkowa), DIRECT (VAT or settlement invoice), DIRECT_CORRECTION.
 */
public enum InvoiceKind {
    GOODS, TRANSPORT, COMMISSION, CORRECTION, PROFORMA, ADVANCE, DIRECT, DIRECT_CORRECTION;

    /** Numbering series (vault 11 §5, 35 §4): FV for sales, FK for corrections, FK/COM for commission. */
    public String series() {
        return switch (this) {
            case GOODS, TRANSPORT, DIRECT -> "FV";
            case CORRECTION, DIRECT_CORRECTION -> "FK";
            case COMMISSION -> "FK/COM";
            case PROFORMA -> "PRO";
            case ADVANCE -> "FZ";
        };
    }

    /** True for the four kinds issued from a sales order; they take no payment and stay out of marketplace flows. */
    public boolean isDirect() {
        return this == PROFORMA || this == ADVANCE || this == DIRECT || this == DIRECT_CORRECTION;
    }

    /**
     * Whether a bank-statement line may be booked on an invoice of this kind: not a correction, and not a direct
     * invoice (issuers number independently, so a direct invoice of another company can share a marketplace number).
     */
    public boolean matchableByBankTransfer() {
        return this != CORRECTION && !isDirect();
    }
}
