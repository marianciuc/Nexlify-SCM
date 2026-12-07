package com.marianciuc.nexifly.billing.ksef.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMValidateContext;
import javax.xml.parsers.DocumentBuilderFactory;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.AccessToken;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.InvoiceStatus;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.OnlineSession;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService.KsefCredentials;
import com.marianciuc.nexifly.billing.ksef.KsefStubServer;
import com.marianciuc.nexifly.billing.ksef.KsefStubServer.Reply;
import com.marianciuc.nexifly.billing.ksef.KsefTokenCache;
import com.marianciuc.nexifly.billing.ksef.TestNips;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import tools.jackson.databind.JsonNode;

/** The KSeF TEST client against a loopback stub (no network): flow, crypto, status mapping and error handling. */
class HttpKsefGatewayTest {

    private static final String NIP = TestNips.random();
    private static final SelfSignedCertificates.Generated CERT = SelfSignedCertificates.generate(NIP, "Stub Seller");
    private static final KsefCredentials CREDENTIALS = new KsefCredentials(NIP, CERT.certificate(), CERT.privateKey());
    private static final String TOKEN_NS = "http://ksef.mf.gov.pl/auth/token/2.0";

    private KsefStubServer stub;
    private HttpKsefGateway gateway;

    @BeforeEach
    void start() {
        stub = new KsefStubServer();
        gateway = gateway(Duration.ofSeconds(5));
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    private HttpKsefGateway gateway(Duration requestTimeout) {
        return new HttpKsefGateway(stub.baseUrl(), HttpKsefGateway.defaultClient(), requestTimeout,
                Duration.ofMillis(1), 5, Clock.systemUTC());
    }

    // --------------------------------------------------------------------------------------------- authentication

    @Test
    void authenticatesChallengeSignedTokenPollRedeem() throws Exception {
        stub.script("GET", "/auth/rev2/.*", Reply.json(200,
                "{\"status\":{\"code\":100,\"description\":\"Uwierzytelnianie w toku\"}}"));

        AccessToken token = gateway.authenticate(CREDENTIALS);

        assertThat(stub.paths()).containsExactly("POST /auth/challenge", "POST /auth/xades-signature",
                "GET " + stub.requests("GET", "/auth/rev2/.*").getFirst().path(),
                "GET " + stub.requests("GET", "/auth/rev2/.*").getFirst().path(), "POST /auth/token/redeem");
        assertThat(token.token()).isEqualTo(stub.accessTokens().getFirst());
        assertThat(token.refreshToken()).isEqualTo(stub.refreshTokens().getFirst());
        assertThat(token.expiresAt()).isBetween(Instant.now().plus(Duration.ofMinutes(14)),
                Instant.now().plus(Duration.ofMinutes(16)));
        assertThat(token.toString()).doesNotContain(token.token()).doesNotContain(token.refreshToken());

        KsefStubServer.Recorded signed = stub.requests("POST", "/auth/xades-signature").getFirst();
        assertThat(signed.header("content-type")).isEqualTo("application/xml");
        assertThat(signed.rawQuery()).isNull(); // no verifyCertificateChain
        Document xml = parse(signed.body());
        assertThat(xml.getDocumentElement().getLocalName()).isEqualTo("AuthTokenRequest");
        assertThat(xml.getDocumentElement().getNamespaceURI()).isEqualTo(TOKEN_NS);
        assertThat(text(xml, TOKEN_NS, "Challenge")).isEqualTo(stub.challenges().getFirst());
        assertThat(text(xml, TOKEN_NS, "Nip")).isEqualTo(NIP);
        assertThat(text(xml, TOKEN_NS, "SubjectIdentifierType")).isEqualTo("certificateSubject");
        assertThat(validates(xml)).isTrue();

        String authToken = stub.authTokens().values().iterator().next();
        stub.requests("GET", "/auth/rev2/.*").forEach(r ->
                assertThat(r.header("authorization")).isEqualTo("Bearer " + authToken));
        assertThat(stub.requests("POST", "/auth/token/redeem").getFirst().header("authorization"))
                .isEqualTo("Bearer " + authToken);
        stub.requests().forEach(r -> {
            assertThat(r.header("accept")).isEqualTo("application/json");
            assertThat(r.header("x-error-format")).isEqualTo("problem-details");
        });
    }

    @Test
    void authenticationThatStaysPendingIsTransientAndAFailedOneIsRejected() {
        stub.script("GET", "/auth/rev2/.*", pending(), pending(), pending(), pending(), pending(), pending());
        assertThatThrownBy(() -> gateway.authenticate(CREDENTIALS)).isInstanceOfSatisfying(KsefTransientException.class,
                e -> assertThat(e.code()).isEqualTo("KSEF_AUTH_PENDING"));

        stub.reset();
        stub.script("GET", "/auth/rev2/.*", Reply.json(200, "{\"status\":{\"code\":460,\"description\":"
                + "\"Błąd certyfikatu\",\"details\":[\"Certyfikat unieważniony\"]}}"));
        assertThatThrownBy(() -> gateway.authenticate(CREDENTIALS)).isInstanceOfSatisfying(KsefRejectedException.class,
                e -> {
                    assertThat(e.code()).isEqualTo("KSEF_AUTH_460");
                    assertThat(e.text()).contains("Błąd certyfikatu").contains("Certyfikat unieważniony");
                });
        assertThat(stub.requests("POST", "/auth/token/redeem")).isEmpty();
    }

    @Test
    void signInHasOneOverallDeadline() {
        HttpKsefGateway bounded = new HttpKsefGateway(stub.baseUrl(), HttpKsefGateway.defaultClient(),
                Duration.ofSeconds(30), Duration.ofMillis(10), 100_000, Duration.ofMillis(400), Clock.systemUTC());
        stub.script("GET", "/auth/rev2/.*", java.util.Collections.nCopies(10_000, pending()).toArray(Reply[]::new));

        long start = System.nanoTime();
        assertThatThrownBy(() -> bounded.authenticate(CREDENTIALS)).isInstanceOfSatisfying(KsefTransientException.class,
                e -> assertThat(e.code()).isEqualTo("KSEF_AUTH_PENDING"));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        assertThat(stub.requests("POST", "/auth/token/redeem")).isEmpty();

        // a step that hangs is cut at the time remaining, not at the 30 s request timeout
        stub.reset();
        stub.script("POST", "/auth/xades-signature", Reply.json(202, "{}").after(Duration.ofSeconds(10)));
        long hang = System.nanoTime();
        assertThatThrownBy(() -> bounded.authenticate(CREDENTIALS)).isInstanceOf(KsefTransientException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - hang)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void authServerStatusesAreTransient() {
        for (int code : new int[] {500, 550}) {
            stub.reset();
            stub.script("GET", "/auth/rev2/.*", Reply.json(200, "{\"status\":{\"code\":" + code
                    + ",\"description\":\"Operacja anulowana\"}}"));
            assertThatThrownBy(() -> gateway.authenticate(CREDENTIALS))
                    .isInstanceOfSatisfying(KsefTransientException.class,
                            e -> assertThat(e.code()).isEqualTo("KSEF_AUTH_" + code));
        }
    }

    @Test
    void rejectionScopeIsInvoiceOnlyForA4xxOnSend() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        OnlineSession session = gateway.openSession(token);
        String send = "/sessions/online/.*/invoices";
        stub.script("POST", send,
                Reply.problem(400, "{\"errors\":[{\"code\":21405,\"description\":\"Zly dokument\"}]}"),
                Reply.problem(401, "{\"title\":\"Unauthorized\"}"),
                Reply.empty(403),
                Reply.problem(404, "{\"title\":\"Sesja nie istnieje\"}"));
        byte[] xml = "<Faktura/>".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> gateway.sendInvoice(token, session, xml)).isInstanceOfSatisfying(
                KsefRejectedException.class, e -> assertThat(e.scope()).isEqualTo(KsefRejectedException.Scope.INVOICE));
        assertThatThrownBy(() -> gateway.sendInvoice(token, session, xml)).isInstanceOfSatisfying(
                KsefRejectedException.class, e -> assertThat(e.scope()).isEqualTo(KsefRejectedException.Scope.CONTEXT));
        assertThatThrownBy(() -> gateway.sendInvoice(token, session, xml)).isInstanceOfSatisfying(
                KsefRejectedException.class, e -> assertThat(e.scope()).isEqualTo(KsefRejectedException.Scope.CONTEXT));
        // the session is closed or expired (12 h): open a new one, the invoice is not at fault
        assertThatThrownBy(() -> gateway.sendInvoice(token, session, xml)).isInstanceOfSatisfying(
                KsefRejectedException.class, e -> {
                    assertThat(e.scope()).isEqualTo(KsefRejectedException.Scope.CONTEXT);
                    assertThat(e.code()).isEqualTo("KSEF_SESSION_GONE");
                    assertThat(e.httpStatus()).isEqualTo(404);
                });

        stub.script("POST", "/sessions/online/.*/close", Reply.problem(400, "{\"title\":\"x\"}"));
        assertThatThrownBy(() -> gateway.closeSession(token, session.reference())).isInstanceOfSatisfying(
                KsefRejectedException.class, e -> assertThat(e.scope()).isEqualTo(KsefRejectedException.Scope.CONTEXT));
        stub.script("GET", "/auth/rev2/.*", Reply.json(200, "{\"status\":{\"code\":415}}"));
        assertThatThrownBy(() -> gateway.authenticate(CREDENTIALS)).isInstanceOfSatisfying(
                KsefRejectedException.class, e -> assertThat(e.scope()).isEqualTo(KsefRejectedException.Scope.CONTEXT));
    }

    /** Live TEST answers 500 (not 404) for a send into a closed session: its own transient code; other 5xx unchanged. */
    @Test
    void http500OnSendIsTheTransientSendServerError() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        OnlineSession session = gateway.openSession(token);
        stub.script("POST", "/sessions/online/.*/invoices",
                Reply.problem(500, "{\"title\":\"Internal Server Error\",\"status\":500}").withHeader("Retry-After", "7"),
                Reply.problem(503, "{\"title\":\"Unavailable\",\"status\":503}"));
        byte[] xml = "<Faktura/>".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> gateway.sendInvoice(token, session, xml)).isInstanceOfSatisfying(
                KsefTransientException.class, e -> {
                    assertThat(e.code()).isEqualTo("KSEF_SEND_SERVER_ERROR");
                    assertThat(e.retryAfter()).isEqualTo(java.time.Duration.ofSeconds(7));
                });
        assertThatThrownBy(() -> gateway.sendInvoice(token, session, xml)).isInstanceOfSatisfying(
                KsefTransientException.class, e -> assertThat(e.code()).isEqualTo("KSEF_SERVER_ERROR"));
    }

    @Test
    void openSessionRefetchesTheKeyOnceAfterA4xx() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        gateway.openSession(token); // key cached
        stub.script("POST", "/sessions/online", Reply.problem(400, "{\"title\":\"Nieznany klucz\"}"));

        OnlineSession session = gateway.openSession(token);

        assertThat(stub.session(session.reference())).isNotNull();
        assertThat(stub.requests("GET", "/security/public-key-certificates")).hasSize(2);

        stub.script("POST", "/sessions/online", Reply.problem(400, "{\"title\":\"a\"}"),
                Reply.problem(400, "{\"title\":\"b\"}"));
        assertThatThrownBy(() -> gateway.openSession(token)).isInstanceOf(KsefRejectedException.class);
        assertThat(stub.requests("GET", "/security/public-key-certificates")).hasSize(3);

        stub.script("POST", "/sessions/online", Reply.problem(401, "{\"title\":\"Unauthorized\"}"));
        assertThatThrownBy(() -> gateway.openSession(token)).isInstanceOfSatisfying(KsefRejectedException.class,
                e -> assertThat(e.code()).isEqualTo("KSEF_UNAUTHORIZED"));
        assertThat(stub.requests("GET", "/security/public-key-certificates")).hasSize(3); // no refetch for a 401
    }

    @Test
    void acceptedStatusWithoutANumberIsABadResponse() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        stub.script("GET", "/sessions/S-1/invoices/I-1", Reply.json(200, "{\"status\":{\"code\":200}}"),
                Reply.json(200, "{\"ksefNumber\":\"  \",\"status\":{\"code\":200}}"));
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> gateway.status(token, "S-1", "I-1"))
                    .isInstanceOfSatisfying(KsefTransientException.class,
                            e -> assertThat(e.code()).isEqualTo("KSEF_BAD_RESPONSE"));
        }
    }

    @Test
    void contextNipMustBeTenDigits() {
        KsefCredentials bad = new KsefCredentials("12345<x/>", CERT.certificate(), CERT.privateKey());
        assertThatThrownBy(() -> gateway.authenticate(bad)).isInstanceOf(KsefRejectedException.class);
        assertThat(stub.requests()).isEmpty();
    }

    @Test
    void refreshesTokenBeforeExpiry() {
        MutableClock clock = new MutableClock(Instant.now());
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("gateway", gateway);
        KsefTokenCache cache = new KsefTokenCache(beans.getBeanProvider(com.marianciuc.nexifly.billing.ksef.KsefGateway.class),
                clock);
        UUID company = UUID.randomUUID();
        AtomicInteger logins = new AtomicInteger();

        AccessToken first = cache.token(company, () -> {
            logins.incrementAndGet();
            return gateway.authenticate(CREDENTIALS);
        });
        AccessToken again = cache.token(company, () -> {
            logins.incrementAndGet();
            return gateway.authenticate(CREDENTIALS);
        });
        assertThat(again).isSameAs(first);
        assertThat(stub.requests("POST", "/auth/token/refresh")).isEmpty();

        clock.set(first.expiresAt().minusSeconds(30)); // inside the 60 s margin
        AccessToken refreshed = cache.token(company, () -> {
            logins.incrementAndGet();
            return gateway.authenticate(CREDENTIALS);
        });

        assertThat(logins).hasValue(1);
        assertThat(refreshed.token()).isNotEqualTo(first.token()).isEqualTo(stub.accessTokens().getLast());
        assertThat(refreshed.refreshToken()).isEqualTo(first.refreshToken()); // the refresh token stays
        assertThat(stub.requests("POST", "/auth/token/refresh")).singleElement()
                .satisfies(r -> assertThat(r.header("authorization")).isEqualTo("Bearer " + first.refreshToken()));

        // a refused refresh falls back to a full login
        clock.set(refreshed.expiresAt().minusSeconds(10));
        stub.script("POST", "/auth/token/refresh", Reply.problem(401, "{\"title\":\"Unauthorized\",\"status\":401}"));
        AccessToken relogged = cache.token(company, () -> {
            logins.incrementAndGet();
            return gateway.authenticate(CREDENTIALS);
        });
        assertThat(logins).hasValue(2);
        assertThat(relogged.token()).isEqualTo(stub.accessTokens().getLast());
    }

    // --------------------------------------------------------------------------------------------- session and send

    @Test
    void opensSessionWithWrappedKeyThatTheStubCanUnwrap() {
        AccessToken token = gateway.authenticate(CREDENTIALS);

        OnlineSession session = gateway.openSession(token);
        OnlineSession second = gateway.openSession(token);

        KsefStubServer.Session seen = stub.session(session.reference());
        assertThat(seen).isNotNull();
        assertThat(seen.key().getEncoded()).isEqualTo(session.key().getEncoded()).hasSize(32);
        assertThat(seen.iv()).isEqualTo(session.iv()).hasSize(16);
        assertThat(second.key().getEncoded()).isNotEqualTo(session.key().getEncoded());
        assertThat(session.toString()).contains(session.reference())
                .doesNotContain(Base64.getEncoder().encodeToString(session.key().getEncoded()));

        JsonNode body = stub.requests("POST", "/sessions/online").getFirst().json();
        assertThat(body.path("formCode").path("systemCode").asString()).isEqualTo("FA (3)");
        assertThat(body.path("formCode").path("schemaVersion").asString()).isEqualTo("1-0E");
        assertThat(body.path("formCode").path("value").asString()).isEqualTo("FA");
        assertThat(body.path("encryption").path("publicKeyId").asString()).isEqualTo(KsefStubServer.SYMMETRIC_KEY_ID);
        assertThat(stub.requests("POST", "/sessions/online").getFirst().header("authorization"))
                .isEqualTo("Bearer " + token.token());
        assertThat(stub.requests("GET", "/security/public-key-certificates")).hasSize(1); // cached
    }

    @Test
    void sentInvoiceDecryptsToTheXmlAndCarriesBothHashesAndSizes() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        OnlineSession session = gateway.openSession(token);
        byte[] xml = "<Faktura>Zakład „Żółć” &amp; Syn</Faktura>".getBytes(StandardCharsets.UTF_8);

        String invoiceRef = gateway.sendInvoice(token, session, xml);

        KsefStubServer.Received received = stub.invoice(invoiceRef);
        assertThat(received).isNotNull();
        assertThat(received.sessionRef()).isEqualTo(session.reference());
        assertThat(received.plain()).isEqualTo(xml);
        KsefCrypto crypto = new KsefCrypto();
        JsonNode body = received.request();
        assertThat(body.path("invoiceHash").asString()).isEqualTo(crypto.sha256Base64(xml));
        assertThat(body.path("invoiceSize").asLong()).isEqualTo(xml.length);
        assertThat(body.path("encryptedInvoiceHash").asString()).isEqualTo(crypto.sha256Base64(received.encrypted()));
        assertThat(body.path("encryptedInvoiceSize").asLong()).isEqualTo(received.encrypted().length);
        assertThat(received.encrypted().length).isEqualTo((xml.length / 16 + 1) * 16);
    }

    @Test
    void statusMapsCodes100_150_200_440AndBusinessError() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        String path = "/sessions/S-1/invoices/I-1";
        stub.script("GET", path,
                Reply.json(200, "{\"referenceNumber\":\"I-1\",\"status\":{\"code\":100,\"description\":"
                        + "\"Faktura przyjęta do dalszego przetwarzania\"}}"),
                Reply.json(200, "{\"status\":{\"code\":150,\"description\":\"Trwa przetwarzanie\"},\"extra\":[1,2]}"),
                Reply.json(200, "{\"ksefNumber\":\"7262182980-20261207-2F9D2B000000-57\",\"status\":{\"code\":200,"
                        + "\"description\":\"Sukces\"},\"upoDownloadUrl\":\"https://elsewhere.example/upo\"}"),
                Reply.json(200, "{\"status\":{\"code\":440,\"description\":\"Duplikat faktury\",\"details\":["
                        + "\"Duplikat faktury. Faktura o numerze KSeF: 7262182980-20261207-2F9D2B000000-57 została już"
                        + " prawidłowo przesłana do systemu w sesji: 20261207-SO-13D0E9A000-A5FAE3B1F0-28\"],"
                        + "\"extensions\":{\"originalSessionReferenceNumber\":\"20261207-SO-13D0E9A000-A5FAE3B1F0-28\","
                        + "\"originalKsefNumber\":\"7262182980-20261207-2F9D2B000000-57\"}}}"),
                Reply.json(200, "{\"status\":{\"code\":450,\"description\":\"Błąd weryfikacji semantyki dokumentu"
                        + " faktury\",\"details\":[\"Element RodzajFaktury jest wymagany\"]}}"));

        InvoiceStatus s100 = gateway.status(token, "S-1", "I-1");
        InvoiceStatus s150 = gateway.status(token, "S-1", "I-1");
        InvoiceStatus s200 = gateway.status(token, "S-1", "I-1");
        InvoiceStatus s440 = gateway.status(token, "S-1", "I-1");
        InvoiceStatus s450 = gateway.status(token, "S-1", "I-1");

        assertThat(s100.code()).isEqualTo(100);
        assertThat(s100.processing()).isTrue();
        assertThat(s150.processing()).isTrue();
        assertThat(s150.description()).isEqualTo("Trwa przetwarzanie");
        assertThat(s200.accepted()).isTrue();
        assertThat(s200.processing()).isFalse();
        assertThat(s200.ksefNumber()).isEqualTo("7262182980-20261207-2F9D2B000000-57");
        assertThat(s440.duplicate()).isTrue();
        assertThat(s440.ksefNumber()).isNull();
        assertThat(s440.originalKsefNumber()).isEqualTo("7262182980-20261207-2F9D2B000000-57");
        assertThat(s440.details()).contains("originalSessionReferenceNumber=20261207-SO-13D0E9A000-A5FAE3B1F0-28");
        assertThat(s440.originalSessionReference()).contains("20261207-SO-13D0E9A000-A5FAE3B1F0-28");
        assertThat(s450.code()).isEqualTo(450);
        assertThat(s450.accepted() || s450.processing() || s450.duplicate()).isFalse();
        assertThat(s450.description()).startsWith("Błąd weryfikacji");
        assertThat(s450.details()).containsExactly("Element RodzajFaktury jest wymagany");
        assertThat(s450.originalSessionReference()).isEmpty();
        assertThat(s450.retryable()).isFalse();
        assertThat(new InvoiceStatus(550, "Operacja została anulowana", null, null, null).retryable()).isTrue();
        assertThat(s440.hasOriginal()).isTrue();
        assertThat(stub.requests("GET", path)).allSatisfy(r ->
                assertThat(r.header("authorization")).isEqualTo("Bearer " + token.token()));
    }

    @Test
    void statusWithoutACodeIsTransient() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        stub.script("GET", "/sessions/S-1/invoices/I-1", Reply.json(200, "{\"status\":{}}"),
                Reply.raw(200, "application/json", "not json".getBytes(StandardCharsets.UTF_8)));

        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> gateway.status(token, "S-1", "I-1"))
                    .isInstanceOfSatisfying(KsefTransientException.class,
                            e -> assertThat(e.code()).isEqualTo("KSEF_BAD_RESPONSE"));
        }
    }

    // --------------------------------------------------------------------------------------------- errors

    @Test
    void http429WithRetryAfterIsTransient() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        stub.script("POST", "/sessions/online", Reply.problem(429, "{\"title\":\"Too many requests\",\"status\":429}")
                .withHeader("Retry-After", "120"));
        stub.script("GET", "/sessions/S-1/invoices/I-1", Reply.empty(429));

        assertThatThrownBy(() -> gateway.openSession(token)).isInstanceOfSatisfying(KsefTransientException.class, e -> {
            assertThat(e.code()).isEqualTo("KSEF_RATE_LIMITED");
            assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(120));
        });
        assertThatThrownBy(() -> gateway.status(token, "S-1", "I-1"))
                .isInstanceOfSatisfying(KsefTransientException.class, e -> {
                    assertThat(e.code()).isEqualTo("KSEF_RATE_LIMITED");
                    assertThat(e.retryAfter()).isEqualTo(KsefHttp.DEFAULT_RETRY_AFTER);
                });
    }

    @Test
    void retryAfterIsParsedDefensively() {
        Instant now = Instant.parse("2026-12-07T10:00:00Z");
        String date = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(now.plusSeconds(90),
                ZoneOffset.UTC));
        assertThat(KsefHttp.retryAfter("120", now)).isEqualTo(Duration.ofSeconds(120));
        assertThat(KsefHttp.retryAfter(" 0 ", now)).isEqualTo(Duration.ZERO);
        assertThat(KsefHttp.retryAfter(date, now)).isEqualTo(Duration.ofSeconds(90));
        assertThat(KsefHttp.retryAfter(DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.ofInstant(now.minusSeconds(90), ZoneOffset.UTC)), now)).isEqualTo(Duration.ZERO);
        assertThat(KsefHttp.retryAfter("99999999", now)).isEqualTo(KsefHttp.MAX_RETRY_AFTER);
        assertThat(KsefHttp.retryAfter("999999999999999999999999", now)).isEqualTo(KsefHttp.MAX_RETRY_AFTER);
        assertThat(KsefHttp.retryAfter("-5", now)).isNull();
        assertThat(KsefHttp.retryAfter("soon", now)).isNull();
        assertThat(KsefHttp.retryAfter("", now)).isNull();
        assertThat(KsefHttp.retryAfter(null, now)).isNull();
    }

    @Test
    void http5xxAndTimeoutAreTransient() throws Exception {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        stub.script("GET", "/sessions/S-1/invoices/I-1",
                Reply.problem(503, "{\"title\":\"Service unavailable\"}").withHeader("Retry-After", "30"),
                Reply.raw(500, "text/html", "<html>boom</html>".getBytes(StandardCharsets.UTF_8)),
                Reply.json(200, "{}").after(Duration.ofSeconds(3)));

        assertThatThrownBy(() -> gateway.status(token, "S-1", "I-1"))
                .isInstanceOfSatisfying(KsefTransientException.class, e -> {
                    assertThat(e.code()).isEqualTo("KSEF_SERVER_ERROR");
                    assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(30));
                });
        assertThatThrownBy(() -> gateway.status(token, "S-1", "I-1"))
                .isInstanceOfSatisfying(KsefTransientException.class, e -> {
                    assertThat(e.code()).isEqualTo("KSEF_SERVER_ERROR");
                    assertThat(e.retryAfter()).isNull();
                });
        HttpKsefGateway impatient = gateway(Duration.ofMillis(300));
        assertThatThrownBy(() -> impatient.status(token, "S-1", "I-1"))
                .isInstanceOfSatisfying(KsefTransientException.class,
                        e -> assertThat(e.code()).isEqualTo("KSEF_TIMEOUT"));

        int closedPort;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = s.getLocalPort();
        }
        HttpKsefGateway nowhere = new HttpKsefGateway(URI.create("http://127.0.0.1:" + closedPort + "/v2"),
                HttpKsefGateway.defaultClient(), Duration.ofSeconds(2), Duration.ofMillis(1), 2, Clock.systemUTC());
        assertThatThrownBy(() -> nowhere.authenticate(CREDENTIALS))
                .isInstanceOfSatisfying(KsefTransientException.class,
                        e -> assertThat(e.code()).isEqualTo("KSEF_NETWORK"));
    }

    @Test
    void http4xxBusinessErrorIsRejectedWithCodeAndText() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        String longText = "x".repeat(5000);
        stub.script("POST", "/sessions/online/S-1/close",
                Reply.problem(400, "{\"title\":\"Bad Request\",\"status\":400,\"detail\":\"Walidacja\",\"errors\":[{"
                        + "\"code\":21405,\"description\":\"Błąd walidacji danych wejściowych\",\"details\":["
                        + "\"publicKeyId nieznany\"]}],\"traceId\":\"abc\"}"),
                Reply.empty(403),
                Reply.problem(401, "{\"title\":\"Unauthorized\",\"detail\":\"token eyJhbGciOi.eyJzdWIiOiIx.c2lnbmF0dXJl"
                        + " expired\"}"),
                Reply.problem(422, "{\"title\":\"" + longText + "\"}"),
                Reply.raw(400, "text/plain", "plain\u0000text\nwith control".getBytes(StandardCharsets.UTF_8)),
                Reply.json(400, "{\"exception\":{\"exceptionDetailList\":[{\"exceptionCode\":21001,"
                        + "\"exceptionDescription\":\"Old format\"}]}}"));

        assertThatThrownBy(() -> gateway.closeSession(token, "S-1")).isInstanceOfSatisfying(KsefRejectedException.class, e -> {
            assertThat(e.code()).isEqualTo("KSEF_21405");
            assertThat(e.httpStatus()).isEqualTo(400);
            assertThat(e.text()).contains("Błąd walidacji danych wejściowych").contains("publicKeyId nieznany");
        });
        assertThatThrownBy(() -> gateway.closeSession(token, "S-1")).isInstanceOfSatisfying(KsefRejectedException.class, e -> {
            assertThat(e.code()).isEqualTo("KSEF_HTTP_403");
            assertThat(e.text()).isNotBlank();
        });
        assertThatThrownBy(() -> gateway.closeSession(token, "S-1")).isInstanceOfSatisfying(KsefRejectedException.class, e -> {
            assertThat(e.code()).isEqualTo("KSEF_UNAUTHORIZED");
            assertThat(e.text()).doesNotContain("eyJhbGciOi").contains("expired");
            assertThat(e.getMessage()).doesNotContain(token.token());
        });
        assertThatThrownBy(() -> gateway.closeSession(token, "S-1")).isInstanceOfSatisfying(KsefRejectedException.class, e -> {
            assertThat(e.code()).isEqualTo("KSEF_HTTP_422");
            assertThat(e.text().length()).isLessThanOrEqualTo(KsefHttp.MAX_TEXT);
        });
        assertThatThrownBy(() -> gateway.closeSession(token, "S-1")).isInstanceOfSatisfying(KsefRejectedException.class, e -> {
            assertThat(e.code()).isEqualTo("KSEF_HTTP_400");
            assertThat(e.text()).doesNotContain("\u0000").doesNotContain("\n").contains("plain");
        });
        assertThatThrownBy(() -> gateway.closeSession(token, "S-1")).isInstanceOfSatisfying(KsefRejectedException.class, e -> {
            assertThat(e.code()).isEqualTo("KSEF_21001");
            assertThat(e.text()).contains("Old format");
        });
    }

    @Test
    void redirectsAreNotFollowedAndOversizedBodiesAreRefused() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        stub.script("GET", "/sessions/S-1/invoices/I-1",
                Reply.empty(302).withHeader("Location", "http://evil.example/steal"),
                Reply.raw(200, "application/json", new byte[KsefHttp.MAX_BODY + 10]));

        assertThatThrownBy(() -> gateway.status(token, "S-1", "I-1"))
                .isInstanceOfSatisfying(KsefTransientException.class,
                        e -> assertThat(e.code()).isEqualTo("KSEF_BAD_RESPONSE"));
        assertThatThrownBy(() -> gateway.status(token, "S-1", "I-1"))
                .isInstanceOfSatisfying(KsefTransientException.class,
                        e -> assertThat(e.code()).isEqualTo("KSEF_RESPONSE_TOO_LARGE"));
        assertThat(stub.requests("GET", "/sessions/S-1/invoices/I-1")).hasSize(2);
    }

    @Test
    void referencesAreEncodedPathSegmentsThatCannotChangeTheTarget() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        stub.script("GET", "/sessions/.*", Reply.json(200, "{\"status\":{\"code\":150}}"));

        gateway.status(token, "S 1?x=1#y", "a/b");

        assertThat(stub.requests("GET", "/sessions/.*")).singleElement().satisfies(r -> {
            assertThat(r.path()).isEqualTo("/sessions/S%201%3Fx%3D1%23y/invoices/a%2Fb");
            assertThat(r.rawQuery()).isNull();
        });
        for (String bad : new String[] {"..", ".", "", null}) {
            assertThatThrownBy(() -> gateway.status(token, bad, "I-1")).isInstanceOfSatisfying(
                    KsefRejectedException.class, e -> assertThat(e.code()).isEqualTo("KSEF_BAD_REFERENCE"));
        }
    }

    // --------------------------------------------------------------------------------------------- close and UPO

    @Test
    void closeAndUpo() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        OnlineSession session = gateway.openSession(token);
        String invoiceRef = gateway.sendInvoice(token, session, "<Faktura/>".getBytes(StandardCharsets.UTF_8));
        InvoiceStatus status = gateway.status(token, session.reference(), invoiceRef);

        gateway.closeSession(token, session.reference());
        Optional<byte[]> upo = gateway.upo(token, session.reference(), status.ksefNumber());

        assertThat(stub.closedSessions()).containsExactly(session.reference());
        assertThat(stub.requests("POST", "/sessions/online/.*/close").getFirst().header("authorization"))
                .isEqualTo("Bearer " + token.token());
        assertThat(upo).hasValueSatisfying(bytes ->
                assertThat(bytes).isEqualTo(KsefStubServer.upoOf(session.reference(), status.ksefNumber())));
        assertThat(stub.requests("GET", ".*/upo").getFirst().path()).isEqualTo("/sessions/" + session.reference()
                + "/invoices/ksef/" + status.ksefNumber() + "/upo");

        stub.script("POST", "/sessions/online/.*/close", Reply.problem(404, "{\"title\":\"Not found\"}"));
        assertThatThrownBy(() -> gateway.closeSession(token, session.reference()))
                .isInstanceOf(KsefRejectedException.class);
    }

    @Test
    void upoMissingIsEmpty() {
        AccessToken token = gateway.authenticate(CREDENTIALS);
        stub.script("GET", ".*/upo",
                Reply.problem(404, "{\"title\":\"Not found\"}"),
                Reply.problem(400, "{\"title\":\"Bad Request\",\"errors\":[{\"code\":21178,\"description\":"
                        + "\"Nie znaleziono UPO dla podanych kryteriów\"}]}"),
                Reply.problem(400, "{\"title\":\"Bad Request\",\"errors\":[{\"code\":21405}]}"));

        assertThat(gateway.upo(token, "S-1", "7262182980-20261207-2F9D2B000000-57")).isEmpty();
        assertThat(gateway.upo(token, "S-1", "7262182980-20261207-2F9D2B000000-57")).isEmpty();
        assertThatThrownBy(() -> gateway.upo(token, "S-1", "7262182980-20261207-2F9D2B000000-57"))
                .isInstanceOf(KsefRejectedException.class);
    }

    @Test
    void defaultConstructorUsesTheConfiguredBaseUrl() {
        HttpKsefGateway configured = new HttpKsefGateway(stub.baseUrl(), Clock.systemUTC());
        assertThat(configured.authenticate(CREDENTIALS).token()).isEqualTo(stub.accessTokens().getFirst());
        assertThat(HttpKsefGateway.defaultClient().followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
        assertThat(HttpKsefGateway.defaultClient().connectTimeout()).contains(Duration.ofSeconds(10));
    }

    // --------------------------------------------------------------------------------------------- helpers

    private static Reply pending() {
        return Reply.json(200, "{\"status\":{\"code\":100,\"description\":\"Uwierzytelnianie w toku\"}}");
    }

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    private static String text(Document d, String ns, String local) {
        return d.getElementsByTagNameNS(ns, local).item(0).getTextContent();
    }

    private static boolean validates(Document signed) throws Exception {
        Element signature = (Element) signed.getElementsByTagNameNS(XMLSignature.XMLNS, "Signature").item(0);
        DOMValidateContext context = new DOMValidateContext(CERT.certificate().getPublicKey(), signature);
        context.setIdAttributeNS((Element) signed.getElementsByTagNameNS(XadesSigner.XADES_NS, "SignedProperties")
                .item(0), null, "Id");
        return XMLSignatureFactory.getInstance("DOM").unmarshalXMLSignature(context).validate(context);
    }

    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant instant) {
            now = instant;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
