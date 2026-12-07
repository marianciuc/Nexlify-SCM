package com.marianciuc.nexifly.billing.ksef.http;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

import javax.crypto.SecretKey;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import com.marianciuc.nexifly.billing.ksef.KsefGateway;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService.KsefCredentials;
import lombok.extern.slf4j.Slf4j;

/**
 * {@link KsefGateway} for {@code billing.ksef.mode=test}: KSeF 2.0 TEST over {@code java.net.http} (connect timeout
 * 10 s, request timeout 30 s, redirects never followed), the endpoints and fields verified in
 * {@code docs/contracts/ksef-test-findings.md}. The base URL comes only from {@code billing.ksef.base-url}, which
 * {@code KsefProperties} restricts to the TEST host (or a loopback stub with {@code allow-fake}).
 *
 * <p>The KSeF public key for session keys ({@code usage = SymmetricKeyEncryption}) is fetched once and kept until it
 * expires or for at most {@link #PUBLIC_KEY_TTL}.
 */
@Slf4j
public class HttpKsefGateway implements KsefGateway {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
    static final Duration AUTH_POLL_INTERVAL = Duration.ofSeconds(1);
    static final int AUTH_MAX_POLLS = 30;
    /** The whole sign-in, challenge to redeem. */
    static final Duration AUTH_DEADLINE = Duration.ofSeconds(60);
    static final Duration PUBLIC_KEY_TTL = Duration.ofHours(6);
    private static final int UPO_NOT_FOUND = 21178;

    private record SessionKey(PublicKey key, String publicKeyId, Instant fetchedAt, Instant validTo) {
    }

    private final KsefHttp http;
    private final KsefAuthenticator authenticator;
    private final KsefCrypto crypto = new KsefCrypto();
    private final Clock clock;
    private volatile SessionKey sessionKey;

    public HttpKsefGateway(URI baseUrl, Clock clock) {
        this(baseUrl, defaultClient(), REQUEST_TIMEOUT, AUTH_POLL_INTERVAL, AUTH_MAX_POLLS, AUTH_DEADLINE, clock);
    }

    HttpKsefGateway(URI baseUrl, HttpClient client, Duration requestTimeout, Duration pollInterval, int maxPolls,
                    Clock clock) {
        this(baseUrl, client, requestTimeout, pollInterval, maxPolls, AUTH_DEADLINE, clock);
    }

    HttpKsefGateway(URI baseUrl, HttpClient client, Duration requestTimeout, Duration pollInterval, int maxPolls,
                    Duration authDeadline, Clock clock) {
        this.http = new KsefHttp(baseUrl, client, requestTimeout, clock);
        this.authenticator = new KsefAuthenticator(http, new XadesSigner(), pollInterval, maxPolls, authDeadline, clock);
        this.clock = clock;
    }

    /** Connect timeout 10 s; redirects are never followed (an answer cannot send a token to another host). */
    static HttpClient defaultClient() {
        return HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public AccessToken authenticate(KsefCredentials credentials) {
        return authenticator.authenticate(credentials);
    }

    @Override
    public AccessToken refresh(AccessToken token) {
        return authenticator.refresh(token);
    }

    @Override
    public OnlineSession openSession(AccessToken token) {
        try {
            return open(token);
        } catch (KsefRejectedException e) {
            if (e.httpStatus() == 401 || e.httpStatus() == 403 || e.httpStatus() < 400) {
                throw e;
            }
            // KSeF may have rotated its public key inside our cache window: fetch it again, once
            log.info("KSeF session open refused ({}): fetching the public key again", e.code());
            sessionKey = null;
            return open(token);
        }
    }

    private OnlineSession open(AccessToken token) {
        SessionKey ksefKey = sessionKey();
        SecretKey aes = crypto.newAesKey();
        byte[] iv = crypto.iv();
        String body = KsefApi.openSessionBody(b64(crypto.wrapKeyRsaOaep(aes, ksefKey.key())), b64(iv),
                ksefKey.publicKeyId());
        String reference = KsefApi.referenceNumber(KsefApi.read(http.expect(http.post("session-open",
                http.uri("/sessions/online"), bearer(token), "application/json", utf8(body)), 201, 200)));
        log.debug("KSeF session {} opened", reference);
        return new OnlineSession(reference, aes, iv);
    }

    @Override
    public String sendInvoice(AccessToken token, OnlineSession session, byte[] xml) {
        if (session == null || xml == null) {
            throw new IllegalArgumentException("A session and a document are required");
        }
        byte[] encrypted = crypto.encryptAesCbc(xml, session.key(), session.iv());
        String body = KsefApi.sendInvoiceBody(crypto.sha256Base64(xml), xml.length, crypto.sha256Base64(encrypted),
                encrypted.length, b64(encrypted));
        KsefHttp.Response response = http.post("invoice-send", http.uri("/sessions/online/{}/invoices",
                session.reference()), bearer(token), "application/json", utf8(body));
        if (response.status() == 404) { // the API's documented answer for a closed or expired session (kept)
            log.info("KSeF session {} is gone (404 on send)", session.reference());
            throw new KsefRejectedException(KsefExceptions.SESSION_GONE, 404, KsefHttp.problem(response).text(),
                    KsefRejectedException.Scope.CONTEXT);
        }
        if (response.status() == 500) {
            // live KSeF TEST answers 500 for a send into a closed or expired session (ksef-test-findings.md); the
            // caller opens a new session and sends once more. A 500 for a malformed body looks the same (known gap).
            log.info("KSeF answered 500 on send in session {}: the session may be closed or expired",
                    session.reference());
            KsefTransientException f = (KsefTransientException) http.failure(response);
            throw new KsefTransientException(KsefExceptions.SEND_SERVER_ERROR, f.retryAfter());
        }
        String reference = KsefApi.referenceNumber(KsefApi.read(http.expect(response,
                KsefRejectedException.Scope.INVOICE, 202, 200)));
        log.debug("KSeF invoice {} sent in session {}", reference, session.reference());
        return reference;
    }

    @Override
    public void closeSession(AccessToken token, String sessionRef) {
        http.expect(http.post("session-close", http.uri("/sessions/online/{}/close", sessionRef), bearer(token),
                "application/json", new byte[0]), 204, 200);
        log.debug("KSeF session {} closed", sessionRef);
    }

    @Override
    public InvoiceStatus status(AccessToken token, String sessionRef, String invoiceRef) {
        InvoiceStatus status = KsefApi.invoiceStatus(KsefApi.read(http.expect(http.get("invoice-status",
                http.uri("/sessions/{}/invoices/{}", sessionRef, invoiceRef), bearer(token)), 200)));
        log.debug("KSeF invoice {} in session {}: status {}", invoiceRef, sessionRef, status.code());
        return status;
    }

    @Override
    public Optional<byte[]> upo(AccessToken token, String sessionRef, String ksefNumber) {
        KsefHttp.Response r = http.get("upo", http.uri("/sessions/{}/invoices/ksef/{}/upo", sessionRef, ksefNumber),
                bearer(token));
        if (r.status() == 200 && r.body().length > 0) {
            return Optional.of(r.body());
        }
        if (r.status() == 404 || (r.status() == 400 && String.valueOf(UPO_NOT_FOUND).equals(KsefHttp.problem(r).code()))) {
            log.debug("KSeF has no UPO for {} in session {} ({})", ksefNumber, sessionRef, r.status());
            return Optional.empty();
        }
        throw http.failure(r); // an empty 200 is an unexpected answer too
    }

    // ------------------------------------------------------------------------------------------------ internals

    private SessionKey sessionKey() {
        Instant now = clock.instant();
        SessionKey current = sessionKey;
        if (usable(current, now)) {
            return current;
        }
        synchronized (this) {
            current = sessionKey;
            if (usable(current, now)) {
                return current;
            }
            KsefApi.PublicKeyCertificate entry = KsefApi.publicKeys(KsefApi.read(http.expect(http.get("public-keys",
                    http.uri("/security/public-key-certificates"), null), 200))).stream()
                    .filter(k -> k.usage().contains(KsefApi.SYMMETRIC_KEY_USAGE) && k.certificate() != null)
                    .filter(k -> k.validTo() == null || now.isBefore(k.validTo()))
                    .findFirst()
                    .orElseThrow(() -> new KsefTransientException(KsefExceptions.BAD_RESPONSE, null));
            current = new SessionKey(publicKey(entry.certificate()), entry.publicKeyId(), now, entry.validTo());
            sessionKey = current;
            return current;
        }
    }

    private static boolean usable(SessionKey key, Instant now) {
        return key != null && now.isBefore(key.fetchedAt().plus(PUBLIC_KEY_TTL))
                && (key.validTo() == null || now.isBefore(key.validTo()));
    }

    private static PublicKey publicKey(String base64Der) {
        try {
            X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(Base64.getDecoder().decode(base64Der)));
            PublicKey key = certificate.getPublicKey();
            if (!"RSA".equals(key.getAlgorithm())) {
                throw new KsefTransientException(KsefExceptions.BAD_RESPONSE, null);
            }
            return key;
        } catch (CertificateException | IllegalArgumentException | ClassCastException e) {
            throw new KsefTransientException(KsefExceptions.BAD_RESPONSE, null);
        }
    }

    private static String bearer(AccessToken token) {
        if (token == null || token.token() == null) {
            throw new KsefRejectedException(KsefExceptions.UNAUTHORIZED, "No access token");
        }
        return token.token();
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
