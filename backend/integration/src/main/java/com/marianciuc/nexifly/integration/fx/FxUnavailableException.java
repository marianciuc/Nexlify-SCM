package com.marianciuc.nexifly.integration.fx;

/** The rate source could not be reached or answered something unusable. */
public class FxUnavailableException extends RuntimeException {

    public FxUnavailableException(String message) {
        super(message);
    }

    public FxUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
