package com.marianciuc.nexifly.commons.error;

/**
 * Cross-service error codes (vault note 05 §7.1). Domain codes ({@code ORDER_INVALID_TRANSITION}, …) live in the
 * owning service and in {@code docs/contracts/error-codes.md}; do not invent new generic codes here.
 */
public final class ErrorCodes {

    public static final String VALIDATION_FAILED = "VALIDATION_FAILED";
    public static final String AUTH_REQUIRED = "AUTH_REQUIRED";
    public static final String FORBIDDEN_ROLE = "FORBIDDEN_ROLE";
    public static final String FORBIDDEN_CAPABILITY = "FORBIDDEN_CAPABILITY";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String RATE_LIMITED = "RATE_LIMITED";
    public static final String DEPENDENCY_UNAVAILABLE = "DEPENDENCY_UNAVAILABLE";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    /** 401: bearer JWT missing, malformed, expired, wrongly signed or from another issuer (ADR-005). */
    public static final String UNAUTHENTICATED = "UNAUTHENTICATED";
    /** 422: {@code Idempotency-Key} reused with a different request body. */
    public static final String IDEMPOTENCY_KEY_REUSED = "IDEMPOTENCY_KEY_REUSED";
    /** 409: a request with the same {@code Idempotency-Key} is still being processed. */
    public static final String IDEMPOTENCY_IN_PROGRESS = "IDEMPOTENCY_IN_PROGRESS";
    /**
     * 409: optimistic-lock conflict ({@code @Version}): another request changed the row first; the client reloads and
     * retries (note 05 §7.1 "конфликт версии"). A service may answer with its own domain code instead
     * (orders: {@code ORDER_CONCURRENT_UPDATE}, note 08 I5).
     */
    public static final String CONCURRENT_UPDATE = "CONCURRENT_UPDATE";

    private ErrorCodes() {
    }

    /** Generic code for a status when nothing more specific is known. */
    public static String forStatus(int status) {
        return switch (status) {
            case 400 -> VALIDATION_FAILED;
            case 401 -> AUTH_REQUIRED;
            case 403 -> FORBIDDEN_ROLE;
            case 404 -> NOT_FOUND;
            case 429 -> RATE_LIMITED;
            case 503 -> DEPENDENCY_UNAVAILABLE;
            case 500 -> INTERNAL_ERROR;
            default -> "HTTP_" + status;
        };
    }
}
