package com.marianciuc.nexifly.billing.ksef;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import javax.crypto.SecretKey;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService.KsefCredentials;

/**
 * The KSeF 2.0 online flow (TEST environment only): sign in, open an online session, send encrypted FA(3) documents,
 * poll their status, close the session and fetch the UPO. Chosen by {@code billing.ksef.mode}: {@code fake} →
 * {@link FakeKsefGateway}, {@code test} → {@code http.HttpKsefGateway}; with {@code off} there is no bean.
 *
 * <p>Every method may throw {@link KsefTransientException} (network error, timeout, HTTP 429 with its
 * {@code Retry-After}, 5xx, an unreadable or incomplete answer, a sign-in not finished within its deadline — try again
 * later) or {@link KsefRejectedException} (any other 4xx; {@code KSEF_UNAUTHORIZED} means the token is no longer
 * accepted). Tokens and keys never appear in an exception, a log line or a {@code toString()}.
 *
 * <p><b>When is an invoice permanently rejected?</b> Only (a) on a {@link KsefRejectedException} whose
 * {@link KsefRejectedException#scope() scope} is {@link KsefRejectedException.Scope#INVOICE INVOICE} (a 4xx answering
 * {@link #sendInvoice} other than 401, 403 and 404 — a 404 there is {@code KSEF_SESSION_GONE}, scope CONTEXT, the
 * API's documented answer for a closed or expired session: open a new one; live KSeF TEST answers 500 instead, the
 * transient {@code KSEF_SEND_SERVER_ERROR}, after which the job also opens a new session and sends once more), or (b)
 * on an {@link InvoiceStatus} that is neither {@link InvoiceStatus#processing()},
 * {@link InvoiceStatus#accepted()}, {@link InvoiceStatus#duplicate()} nor {@link InvoiceStatus#retryable()}.
 * A {@code CONTEXT} refusal (sign-in, session, 401, 403) and every transient failure leave the invoice to be retried.
 */
public interface KsefGateway {

    /**
     * Challenge → XAdES-signed {@code AuthTokenRequest} → poll → redeem: an access and a refresh token. Bounded by one
     * overall deadline (60 s in {@code mode=test}); not finished by then → transient {@code KSEF_AUTH_PENDING}. A
     * sign-in status 500/550 is transient, other failed statuses are rejected ({@code KSEF_AUTH_<n>}, scope CONTEXT).
     */
    AccessToken authenticate(KsefCredentials credentials);

    /**
     * A new access token from the refresh token ({@code POST /auth/token/refresh}); the refresh token stays the same.
     * {@link KsefRejectedException} when the refresh token is no longer accepted: sign in again.
     */
    AccessToken refresh(AccessToken token);

    /**
     * {@code POST /sessions/online}: FA(3), a fresh AES-256 key and IV wrapped with the KSeF public key. A 4xx (other
     * than 401/403/429) re-fetches the public key once and retries (KSeF may have rotated it).
     */
    OnlineSession openSession(AccessToken token);

    /**
     * Encrypts and sends one FA(3) document; returns the invoice reference number KSeF assigned ({@code …-EE-…}).
     * A 404 (the API's documented answer for a closed or expired session) is {@code KSEF_SESSION_GONE} with scope
     * CONTEXT; a 500 (what live KSeF TEST answers for a closed or expired session, and for a malformed body) is the
     * transient {@code KSEF_SEND_SERVER_ERROR}; other 5xx are {@code KSEF_SERVER_ERROR}.
     */
    String sendInvoice(AccessToken token, OnlineSession session, byte[] xml);

    /** {@code POST /sessions/online/{sessionRef}/close}. Statuses stay pollable after the close. */
    void closeSession(AccessToken token, String sessionRef);

    /** {@code GET /sessions/{sessionRef}/invoices/{invoiceRef}}, mapped to an {@link InvoiceStatus}. */
    InvoiceStatus status(AccessToken token, String sessionRef, String invoiceRef);

    /**
     * The UPO of an accepted invoice, {@code GET /sessions/{sessionRef}/invoices/ksef/{ksefNumber}/upo}, as the raw
     * XML bytes. {@code sessionRef} must be the session that <em>accepted</em> the invoice — for a duplicate (440) the
     * {@link InvoiceStatus#originalSessionReference() original session} with the {@link InvoiceStatus#originalKsefNumber()
     * original number}; there is no UPO by KSeF number alone. Empty when KSeF has none (404, or 400 with code 21178).
     */
    Optional<byte[]> upo(AccessToken token, String sessionRef, String ksefNumber);

    /** An access token (15 min on TEST) with the refresh token (7 days) it can be renewed with. */
    record AccessToken(String token, Instant expiresAt, String refreshToken) {

        @Override
        public String toString() {
            return "AccessToken[expiresAt=" + expiresAt + "]";
        }
    }

    /** An open online session: its reference and the AES key and IV every document of it is encrypted with. */
    record OnlineSession(String reference, SecretKey key, byte[] iv) {

        @Override
        public String toString() {
            return "OnlineSession[reference=" + reference + "]";
        }
    }

    /**
     * The processing status of one invoice:
     * <ul>
     *   <li>{@code 100}/{@code 150}: still processing ({@link #processing()});</li>
     *   <li>{@code 200}: accepted ({@link #accepted()}), {@code ksefNumber} always set (a 200 without one is a
     *       transient {@code KSEF_BAD_RESPONSE}, never an accepted status);</li>
     *   <li>{@code 440}: a duplicate of an invoice KSeF already accepted ({@link #duplicate()}). The original's number
     *       and session come from {@code status.extensions}; <b>either may be absent</b>: {@code originalKsefNumber}
     *       is then null and {@link #originalSessionReference()} empty — check {@link #hasOriginal()} first. The
     *       session is carried in {@code details} as {@code originalSessionReferenceNumber=<ref>};</li>
     *   <li>{@code 500}/{@code 550}: KSeF failed or cancelled the processing ("Spróbuj ponownie"): send again
     *       ({@link #retryable()});</li>
     *   <li>anything else: refused for a business reason, {@code description} and {@code details} as KSeF wrote
     *       them (e.g. 450 for an XSD-invalid document).</li>
     * </ul>
     * {@code ksefNumber} is null unless accepted; {@code description} may be null; {@code details} is never null.
     */
    record InvoiceStatus(int code, String description, String ksefNumber, String originalKsefNumber,
                         List<String> details) {

        public static final int RECEIVED = 100;
        public static final int PROCESSING = 150;
        public static final int ACCEPTED = 200;
        public static final int DUPLICATE = 440;
        /** KSeF-side processing error, documented in the OpenAPI (not seen on TEST). */
        public static final int SERVER_FAILURE = 500;
        /** "Operacja została anulowana przez system … Spróbuj ponownie" (findings, Statuses). */
        public static final int CANCELLED_RETRY = 550;
        /** Prefix of the {@code details} entry that names the session of the original of a duplicate. */
        public static final String ORIGINAL_SESSION_PREFIX = "originalSessionReferenceNumber=";

        public InvoiceStatus {
            details = details == null ? List.of() : List.copyOf(details);
        }

        public boolean processing() {
            return code == RECEIVED || code == PROCESSING;
        }

        public boolean accepted() {
            return code == ACCEPTED;
        }

        public boolean duplicate() {
            return code == DUPLICATE;
        }

        /** KSeF asks for the document to be sent again (500, 550): not a rejection of the invoice. */
        public boolean retryable() {
            return code == SERVER_FAILURE || code == CANCELLED_RETRY;
        }

        /** A duplicate whose original number and session are both known (its UPO can be fetched). */
        public boolean hasOriginal() {
            return originalKsefNumber != null && !originalKsefNumber.isBlank() && originalSessionReference().isPresent();
        }

        /** The session reference of the original of a duplicate (440), for its UPO; empty when KSeF did not name it. */
        public Optional<String> originalSessionReference() {
            return details.stream().filter(d -> d.startsWith(ORIGINAL_SESSION_PREFIX))
                    .map(d -> d.substring(ORIGINAL_SESSION_PREFIX.length())).filter(s -> !s.isBlank()).findFirst();
        }
    }
}
