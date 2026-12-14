package com.marianciuc.nexifly.commons.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * What an {@code Idempotency-Key} is unique within: the caller, the key and the endpoint (method + path).
 *
 * @param userId gateway user id
 * @param method HTTP method
 * @param path   request URI (without query string)
 * @param key    the {@code Idempotency-Key} header value
 */
public record IdempotencyScope(String userId, String method, String path, String key) {

    public IdempotencyScope {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(key, "key");
    }

    /** Stable 64-char hex id (SHA-256), used as the storage key. */
    public String id() {
        return sha256Hex((userId + "\n" + method + "\n" + path + "\n" + key).getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
