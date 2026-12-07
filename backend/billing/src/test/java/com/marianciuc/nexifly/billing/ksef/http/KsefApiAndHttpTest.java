package com.marianciuc.nexifly.billing.ksef.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.AccessToken;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.InvoiceStatus;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.OnlineSession;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService.KsefCredentials;
import com.marianciuc.nexifly.billing.ksef.KsefStubServer;
import com.marianciuc.nexifly.billing.ksef.KsefStubServer.Reply;
import com.marianciuc.nexifly.billing.ksef.TestNips;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Edge cases of the KSeF JSON parsing and the transport that the flow tests do not reach. */
class KsefApiAndHttpTest {

    private static JsonNode json(String s) {
        return KsefHttp.JSON.readTree(s);
    }

    private static KsefHttp.Response response(int status, String body) {
        return new KsefHttp.Response(status, HttpHeaders.of(Map.of(), (a, b) -> true),
                body.getBytes(StandardCharsets.UTF_8));
    }

    private static void bad(Runnable r) {
        assertThatThrownBy(r::run).isInstanceOfSatisfying(KsefTransientException.class,
                e -> assertThat(e.code()).isEqualTo("KSEF_BAD_RESPONSE"));
    }

    @Test
    void unreadableOrIncompleteBodiesAreBadResponses() {
        bad(() -> KsefApi.read(response(200, "")));
        bad(() -> KsefApi.read(response(200, "null")));
        bad(() -> KsefApi.read(response(200, "{")));
        bad(() -> KsefApi.publicKeys(json("{}")));
        bad(() -> KsefApi.challenge(json("{\"challenge\":\"  \"}")));
        bad(() -> KsefApi.challenge(json("{\"challenge\":{\"x\":1}}")));
        bad(() -> KsefApi.authStatus(json("{\"status\":{\"code\":[1]}}")));
        bad(() -> KsefApi.authStatus(json("{\"status\":{\"code\":\"abc\"}}")));
        bad(() -> KsefApi.invoiceStatus(json("{\"status\":{\"code\":\"12345\"}}")));
        bad(() -> KsefApi.invoiceStatus(json("{\"status\":{\"code\":true}}")));
        bad(() -> KsefApi.tokens(json("{\"accessToken\":{\"token\":\"a\"}}"), Instant.EPOCH, Instant.EPOCH));
        bad(() -> KsefApi.referenceNumber(json("{\"referenceNumber\":null}")));
    }

    @Test
    void lenientValuesAreAccepted() {
        assertThat(KsefApi.authStatus(json("{\"status\":{\"code\":\"200\"}}")).code()).isEqualTo(200);
        assertThat(KsefApi.authStatus(json("{\"status\":{\"code\":100}}")).description()).isNull();
        InvoiceStatus s = KsefApi.invoiceStatus(json("{\"ksefNumber\":\"N\",\"status\":{\"code\":\"200\","
                + "\"details\":[\"a\",null,\"\",{\"x\":1}]}}"));
        assertThat(s.code()).isEqualTo(200);
        assertThat(s.ksefNumber()).isEqualTo("N");
        assertThat(s.description()).isNull();
        assertThat(s.details()).containsExactly("a");
        InvoiceStatus dup = KsefApi.invoiceStatus(json("{\"status\":{\"code\":440}}"));
        assertThat(dup.originalKsefNumber()).isNull();
        assertThat(dup.originalSessionReference()).isEmpty();
        assertThat(dup.hasOriginal()).isFalse();
        assertThat(new InvoiceStatus(440, null, null, null, List.of("originalSessionReferenceNumber=")))
                .satisfies(x -> assertThat(x.originalSessionReference()).isEmpty());

        List<KsefApi.PublicKeyCertificate> keys = KsefApi.publicKeys(json("[{\"certificate\":\"c\",\"usage\":["
                + "\"SymmetricKeyEncryption\",null],\"validTo\":\"2027-01-01T00:00:00+01:00\"},{\"usage\":\"x\"}]"));
        assertThat(keys).hasSize(2);
        assertThat(keys.getFirst().usage()).containsExactly("SymmetricKeyEncryption");
        assertThat(keys.getFirst().validTo()).isEqualTo(Instant.parse("2026-12-31T23:00:00Z"));
        assertThat(keys.get(1).validTo()).isNull();

        Instant fallback = Instant.parse("2030-01-01T00:00:00Z");
        assertThat(KsefApi.instant(json("\"2026-12-07T10:00:00Z\""), fallback)).isEqualTo(Instant.parse(
                "2026-12-07T10:00:00Z"));
        assertThat(KsefApi.instant(json("\"tomorrow\""), fallback)).isEqualTo(fallback);
        assertThat(KsefApi.instant(json("null"), fallback)).isEqualTo(fallback);
        KsefApi.Token t = KsefApi.accessToken(json("{\"accessToken\":{\"token\":\"secret\",\"validUntil\":\"x\"}}"),
                fallback);
        assertThat(t.validUntil()).isEqualTo(fallback);
        assertThat(t.toString()).doesNotContain("secret");
        assertThat(KsefApi.openSessionBody("k", "iv", null)).doesNotContain("publicKeyId");
    }

    @Test
    void problemTextsAndCodes() {
        assertThat(KsefHttp.problem(response(400, "[1,2]")).text()).isEqualTo("[1,2]");
        assertThat(KsefHttp.problem(response(400, "")).code()).isNull();
        KsefHttp.Problem p = KsefHttp.problem(response(400, "{\"errors\":[{\"code\":\"x1\",\"description\":\"d\"}],"
                + "\"exception\":{\"exceptionDetailList\":[{\"exceptionCode\":7}]}}"));
        assertThat(p.code()).isEqualTo("7");
        assertThat(p.text()).isEqualTo("d");
        assertThat(KsefHttp.problem(response(400, "{\"errors\":[]}")).text()).isEmpty();
        assertThat(KsefHttp.problem(response(400, "{\"detail\":\"  \",\"title\":\"T\"}")).text()).isEqualTo("T");
        assertThat(KsefHttp.safeText(null)).isEmpty();
        assertThat(KsefHttp.retryAfter("Mon, 07 Dec 2026 12:00:00 GMT", Instant.parse("2026-12-07T10:00:00Z")))
                .isEqualTo(KsefHttp.MAX_RETRY_AFTER);
    }

    @Test
    void baseUrlAndSegments() {
        KsefHttp http = new KsefHttp(URI.create("http://127.0.0.1:1/v2//"), HttpKsefGateway.defaultClient(),
                Duration.ofSeconds(1), Clock.systemUTC());
        assertThat(http.uri("/sessions/{}/invoices/{}", "ż ł", "x").toString())
                .isEqualTo("http://127.0.0.1:1/v2/sessions/%C5%BC%20%C5%82/invoices/x");
        assertThatThrownBy(() -> http.uri("/sessions/{}/invoices/{}", "only-one"))
                .isInstanceOf(KsefRejectedException.class);
        assertThatThrownBy(() -> new KsefHttp(URI.create("http://127.0.0.1:1/v2?x=1"), HttpKsefGateway.defaultClient(),
                Duration.ofSeconds(1), Clock.systemUTC())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new KsefHttp(URI.create("http://127.0.0.1:1/v2#f"), HttpKsefGateway.defaultClient(),
                Duration.ofSeconds(1), Clock.systemUTC())).isInstanceOf(IllegalArgumentException.class);
        assertThat(http.failure(response(102, "")))
                .isInstanceOfSatisfying(KsefTransientException.class, e -> assertThat(e.code()).isEqualTo("KSEF_BAD_RESPONSE"));
    }

    @Test
    void authTokenRequestEscapesEverything() {
        String xml = new String(KsefAuthenticator.authTokenRequest("a&b<c>\"d'e\u0001\tf", "1234567890"),
                StandardCharsets.UTF_8);
        assertThat(xml).contains("<Challenge>a&amp;b&lt;c&gt;&quot;d&apos;e\tf</Challenge>");
    }

    @Test
    void gatewayGuardsAndPublicKeyProblems() {
        try (KsefStubServer stub = new KsefStubServer()) {
            HttpKsefGateway gateway = new HttpKsefGateway(stub.baseUrl(), HttpKsefGateway.defaultClient(),
                    Duration.ofSeconds(5), Duration.ofMillis(1), 3, Clock.systemUTC());
            String nip = TestNips.random();
            var cert = SelfSignedCertificates.generate(nip, "Guard");
            for (KsefCredentials c : new KsefCredentials[] {null, new KsefCredentials(null, null, null),
                    new KsefCredentials(nip, null, cert.privateKey()), new KsefCredentials(nip, cert.certificate(), null)}) {
                assertThatThrownBy(() -> gateway.authenticate(c)).isInstanceOf(KsefRejectedException.class);
            }
            assertThatThrownBy(() -> gateway.refresh(null)).isInstanceOf(KsefRejectedException.class);
            assertThatThrownBy(() -> gateway.refresh(new AccessToken("a", Instant.MAX, null)))
                    .isInstanceOf(KsefRejectedException.class);
            assertThatThrownBy(() -> gateway.openSession(null)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> gateway.closeSession(new AccessToken(null, Instant.MAX, null), "S"))
                    .isInstanceOf(KsefRejectedException.class);
            AccessToken token = gateway.authenticate(new KsefCredentials(nip, cert.certificate(), cert.privateKey()));
            OnlineSession session = gateway.openSession(token);
            assertThatThrownBy(() -> gateway.sendInvoice(token, null, new byte[1]))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> gateway.sendInvoice(token, session, null))
                    .isInstanceOf(IllegalArgumentException.class);

            // a sign-in refused without description, with details only
            stub.script("GET", "/auth/rev2/.*", Reply.json(200, "{\"status\":{\"code\":415,\"details\":[\"no rights\"]}}"));
            assertThatThrownBy(() -> gateway.authenticate(new KsefCredentials(nip, cert.certificate(),
                    cert.privateKey()))).isInstanceOfSatisfying(KsefRejectedException.class,
                    e -> assertThat(e.text()).isEqualTo("no rights"));

            // the UPO answered 200 without a body is not a UPO
            stub.script("GET", ".*/upo", Reply.empty(200), Reply.problem(400, "{\"title\":\"x\"}"));
            bad(() -> gateway.upo(token, "S", "N"));
            assertThatThrownBy(() -> gateway.upo(token, "S", "N")).isInstanceOf(KsefRejectedException.class);
        }
        for (String keys : new String[] {
                "[{\"certificate\":\"AAAA\",\"usage\":[\"KsefTokenEncryption\"]}]",
                "[{\"certificate\":\"!!!\",\"usage\":[\"SymmetricKeyEncryption\"]}]",
                "[{\"usage\":[\"SymmetricKeyEncryption\"]}]",
                "[{\"certificate\":\"AAAA\",\"usage\":[\"SymmetricKeyEncryption\"],\"validTo\":\"2000-01-01T00:00:00Z\"}]"}) {
            try (KsefStubServer stub = new KsefStubServer()) {
                HttpKsefGateway gateway = new HttpKsefGateway(stub.baseUrl(), Clock.systemUTC());
                stub.script("GET", "/security/public-key-certificates", Reply.json(200, keys));
                bad(() -> gateway.openSession(new AccessToken("t", Instant.MAX, null)));
            }
        }
    }
}
