package com.marianciuc.nexifly.logistic.courier;

/** A carrier call failed; {@link Kind} decides the API answer (spec §5.6). Never carries the token or the request body. */
public class CarrierException extends RuntimeException {

    public enum Kind { UNAVAILABLE, TIMEOUT, REJECTED, EMPTY_RESPONSE, NOT_READY }

    private final Kind kind;

    public CarrierException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public CarrierException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
