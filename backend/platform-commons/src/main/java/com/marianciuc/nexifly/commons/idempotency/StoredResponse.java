package com.marianciuc.nexifly.commons.idempotency;

/**
 * Response kept for replay.
 *
 * @param status      HTTP status
 * @param contentType {@code Content-Type}, may be {@code null}
 * @param location    {@code Location} header (201 Created), may be {@code null}
 * @param body        raw body bytes, never {@code null}
 */
public record StoredResponse(int status, String contentType, String location, byte[] body) {

    public StoredResponse {
        body = body == null ? new byte[0] : body;
    }
}
