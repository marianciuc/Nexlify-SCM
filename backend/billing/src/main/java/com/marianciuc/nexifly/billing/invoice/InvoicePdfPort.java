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

    /**
     * The state of {@code inv} its PDF depends on, as one short string. A PDF stored with another string is stale and
     * is drawn again when asked for; {@code null} (the default): the PDF never goes stale.
     */
    default String freshness(Invoice inv) {
        return null;
    }

    /** Refuses the current user an invoice this port supports (404 / 403); the default allows everyone who sees it. */
    default void checkAccess(Invoice inv) {
    }

    /** Whether {@link #checkAccess} would let the current user read the invoice (for lists, which leave it out). */
    default boolean readable(Invoice inv) {
        return true;
    }
}
