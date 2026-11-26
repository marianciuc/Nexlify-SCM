package com.marianciuc.nexifly.commons.idempotency;

/**
 * What the store already holds for a scope.
 *
 * @param requestHash SHA-256 (hex) of the body of the request that reserved the key
 * @param response    stored response, or {@code null} while that request is still in flight
 */
public record IdempotencyRecord(String requestHash, StoredResponse response) {

    public boolean inProgress() {
        return response == null;
    }
}
