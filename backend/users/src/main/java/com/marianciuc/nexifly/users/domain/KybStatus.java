package com.marianciuc.nexifly.users.domain;

/** Company KYB status (vault 37 §6). BLOCKED is a separate flag on {@link Company}. */
public enum KybStatus {
    NOT_VERIFIED, PENDING, VERIFIED, REJECTED, REVERIFICATION_DUE
}
