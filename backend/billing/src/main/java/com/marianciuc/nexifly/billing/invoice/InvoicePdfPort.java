package com.marianciuc.nexifly.billing.invoice;

/**
 * A renderer of the PDF of some invoices that {@link InvoiceDocuments} asks first: the first port that
 * {@link #supports} an invoice draws it, anything else goes to {@link InvoicePdfRenderer}. {@code invoice} offers the
 * port and never knows who implements it.
 */
public interface InvoicePdfPort {

    boolean supports(Invoice inv);

    /** The PDF of an invoice this port supports; computed from stored data only. */
    byte[] render(Invoice inv);
}
