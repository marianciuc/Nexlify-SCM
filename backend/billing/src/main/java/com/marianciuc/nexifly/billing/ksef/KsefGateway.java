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
 * {@code Retry-After}, 5xx, an unreadable answer — try again later) or {@link KsefRejectedException} (any other 4xx
 * — the request itself is refused; {@code KSEF_UNAUTHORIZED} means the token is no longer accepted). Tokens and keys
 * never appear in an exception, a log line or a {@code toString()}.
 */
public interface KsefGateway {

    /** Challenge → XAdES-signed {@code AuthTokenRequest} → poll → redeem: an access and a refresh token. */
    AccessToken authenticate(KsefCredentials credentials);

    /**
     * A new access token from the refresh token ({@code POST /auth/token/refresh}); the refresh token stays the same.
     * {@link KsefRejectedException} when the refresh token is no longer accepted: sign in again.
     */
    AccessToken refresh(AccessToken token);

    /** {@code POST /sessions/online}: FA(3), a fresh AES-256 key and IV wrapped with the KSeF public key. */
    OnlineSession openSession(AccessToken token);

    /** Encrypts and sends one FA(3) document; returns the invoice reference number KSeF assigned ({@code …-EE-…}). */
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
     * The processing status of one invoice. {@code 100}/{@code 150}: still processing; {@code 200}: accepted,
     * {@code ksefNumber} set; {@code 440}: a duplicate of an invoice KSeF already accepted, {@code originalKsefNumber}
     * set and the original session in {@code details} as {@code originalSessionReferenceNumber=<ref>}; anything else:
     * refused for a business reason, {@code description} and {@code details} as KSeF wrote them.
     */
    record InvoiceStatus(int code, String description, String ksefNumber, String originalKsefNumber,
                         List<String> details) {

        public static final int RECEIVED = 100;
        public static final int PROCESSING = 150;
        public static final int ACCEPTED = 200;
        public static final int DUPLICATE = 440;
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

        /** The session reference of the original of a duplicate (440), for its UPO. */
        public Optional<String> originalSessionReference() {
            return details.stream().filter(d -> d.startsWith(ORIGINAL_SESSION_PREFIX))
                    .map(d -> d.substring(ORIGINAL_SESSION_PREFIX.length())).filter(s -> !s.isBlank()).findFirst();
        }
    }
}
