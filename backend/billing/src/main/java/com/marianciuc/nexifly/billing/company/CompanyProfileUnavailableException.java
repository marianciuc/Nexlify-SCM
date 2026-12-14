package com.marianciuc.nexifly.billing.company;

/** Transient: users has no answer and billing has no snapshot. Retried by the Kafka error handler. */
public class CompanyProfileUnavailableException extends RuntimeException {

    public CompanyProfileUnavailableException(String message) {
        super(message);
    }
}
