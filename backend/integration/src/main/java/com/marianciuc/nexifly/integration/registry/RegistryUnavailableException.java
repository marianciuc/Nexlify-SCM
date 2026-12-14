package com.marianciuc.nexifly.integration.registry;

/** The registry did not answer usefully (timeout, 5xx, malformed body, LIVE adapter not configured). */
public class RegistryUnavailableException extends RuntimeException {

    public RegistryUnavailableException(String message) {
        super(message);
    }

    public RegistryUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
