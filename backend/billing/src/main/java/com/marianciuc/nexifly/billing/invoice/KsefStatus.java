package com.marianciuc.nexifly.billing.invoice;

/** Where an invoice stands with KSeF; {@code NOT_APPLICABLE} for every marketplace invoice and for pro formas. */
public enum KsefStatus {
    NOT_APPLICABLE, PENDING, SENT, ACCEPTED, REJECTED
}
