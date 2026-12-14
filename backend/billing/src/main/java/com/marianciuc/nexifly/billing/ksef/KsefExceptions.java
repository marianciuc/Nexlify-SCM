package com.marianciuc.nexifly.billing.ksef;

import java.time.Duration;

/**
 * Failures of the {@link KsefGateway}. Neither kind is an HTTP error of our API: the caller decides (retry, mark the
 * submission rejected, report a failed connection check). Messages carry the code and, for a refusal, KSeF's own text
 * (truncated, control characters and anything token-like removed) — never a token, key or certificate.
 */
public final class KsefExceptions {

    /** Network error (connection refused, reset, DNS). */
    public static final String NETWORK = "KSEF_NETWORK";
    /** No answer within the request timeout. */
    public static final String TIMEOUT = "KSEF_TIMEOUT";
    /** HTTP 429; {@code retryAfter} from the header (default when missing or unreadable). */
    public static final String RATE_LIMITED = "KSEF_RATE_LIMITED";
    /** HTTP 5xx. */
    public static final String SERVER_ERROR = "KSEF_SERVER_ERROR";
    /** An answer that is not what the API documents (unexpected status, redirect, unreadable or incomplete body). */
    public static final String BAD_RESPONSE = "KSEF_BAD_RESPONSE";
    /** An answer larger than the client reads. */
    public static final String RESPONSE_TOO_LARGE = "KSEF_RESPONSE_TOO_LARGE";
    /** The sign-in did not finish within its overall deadline (60 s), or was still in progress at the last poll. */
    public static final String AUTH_PENDING = "KSEF_AUTH_PENDING";
    /**
     * HTTP 404 answering {@code sendInvoice}: the API's documented answer for a closed or expired session (12 h); open a
     * new one. Live KSeF TEST was not seen to answer it — it answers 500 there ({@link #SEND_SERVER_ERROR}).
     */
    public static final String SESSION_GONE = "KSEF_SESSION_GONE";
    /**
     * HTTP 500 answering {@code sendInvoice} (transient): live KSeF TEST answers it for a send into a closed or expired
     * session, so the job opens a new session and sends once more; a 500 again backs off like any 5xx. A 500 for a
     * malformed body is indistinguishable from it (known gap: our FA(3) is XSD-validated before it is sent).
     */
    public static final String SEND_SERVER_ERROR = "KSEF_SEND_SERVER_ERROR";
    /** HTTP 401: the token is not (or no longer) accepted. */
    public static final String UNAUTHORIZED = "KSEF_UNAUTHORIZED";
    /** A reference number that cannot be a path segment (empty, {@code .} or {@code ..}). */
    public static final String BAD_REFERENCE = "KSEF_BAD_REFERENCE";
    /** The context NIP of the credentials is not 10 digits. */
    public static final String BAD_CONTEXT_NIP = "KSEF_BAD_CONTEXT_NIP";

    private KsefExceptions() {
    }

    /** A gateway failure with a stable {@code code}. */
    public abstract static sealed class KsefException extends RuntimeException
            permits KsefTransientException, KsefRejectedException {

        private final String code;

        KsefException(String code, String message) {
            super(message, null, false, false);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /** Try again later: network, timeout, 429, 5xx, an unreadable answer. {@code retryAfter} may be null (no hint). */
    public static final class KsefTransientException extends KsefException {

        private final Duration retryAfter;

        public KsefTransientException(String code, Duration retryAfter) {
            super(code, code + (retryAfter == null ? "" : " (retry after " + retryAfter.toSeconds() + " s)"));
            this.retryAfter = retryAfter;
        }

        public Duration retryAfter() {
            return retryAfter;
        }
    }

    /**
     * KSeF refused the request (4xx other than 429, or a failed sign-in status): {@code KSEF_UNAUTHORIZED} for 401,
     * {@code KSEF_<n>} when KSeF names an error code {@code n}, {@code KSEF_AUTH_<n>} for a sign-in status {@code n},
     * otherwise {@code KSEF_HTTP_<status>}. {@code httpStatus} is 0 when the refusal was not an HTTP status.
     *
     * <p>{@link #scope()} says whose fault it is: {@link Scope#INVOICE} only for a 4xx (not 401/403/404) answering
     * {@code sendInvoice} — the document itself is refused (404 there is {@code KSEF_SESSION_GONE}, the API's
     * documented answer for a closed or expired session; live TEST answers 500 instead, which is transient
     * {@code KSEF_SEND_SERVER_ERROR}); everything else (sign-in, session open/close, status,
     * UPO, 401, 403) is {@link Scope#CONTEXT}: the company's credentials, rights or the job are at fault, and the
     * invoice must not be marked rejected for it.
     */
    public static final class KsefRejectedException extends KsefException {

        /** Whose fault a refusal is. */
        public enum Scope {
            /** The document sent is refused: the invoice may be marked rejected. */
            INVOICE,
            /** Credentials, rights, session or job: retry the invoice later, report the company's problem. */
            CONTEXT
        }

        private final int httpStatus;
        private final String text;
        private final Scope scope;

        public KsefRejectedException(String code, String text) {
            this(code, 0, text, Scope.CONTEXT);
        }

        public KsefRejectedException(String code, int httpStatus, String text) {
            this(code, httpStatus, text, Scope.CONTEXT);
        }

        public KsefRejectedException(String code, int httpStatus, String text, Scope scope) {
            super(code, code + (text == null || text.isBlank() ? "" : ": " + text));
            this.httpStatus = httpStatus;
            this.text = text == null ? "" : text;
            this.scope = scope == null ? Scope.CONTEXT : scope;
        }

        public int httpStatus() {
            return httpStatus;
        }

        public String text() {
            return text;
        }

        public Scope scope() {
            return scope;
        }
    }
}
