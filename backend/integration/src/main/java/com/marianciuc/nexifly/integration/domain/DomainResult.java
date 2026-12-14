package com.marianciuc.nexifly.integration.domain;

/** Outcome of one domain call for one import row (spec 24 §5 alt-branches). */
public record DomainResult(Status status, int httpStatus, boolean created, String internalId, String code,
                           String detail) {

    public enum Status {
        /** 2xx. */
        APPLIED,
        /** 409 with the same Idempotency-Key / unchanged content. */
        DUPLICATE,
        /** 4xx ProblemDetail: business rejection, no retry. */
        REJECTED,
        /** 5xx, timeout, connection refused: retryable. */
        UNAVAILABLE
    }

    public static DomainResult applied(int http, boolean created, String internalId) {
        return new DomainResult(Status.APPLIED, http, created, internalId, null, null);
    }

    public static DomainResult unavailable(int http, String detail) {
        return new DomainResult(Status.UNAVAILABLE, http, false, null, "DOMAIN_UNAVAILABLE", detail);
    }
}
