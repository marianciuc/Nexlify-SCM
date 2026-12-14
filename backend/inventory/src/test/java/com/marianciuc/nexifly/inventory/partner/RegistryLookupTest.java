package com.marianciuc.nexifly.inventory.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.marianciuc.nexifly.commons.http.InternalHttpProperties;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.commons.http.InternalTokenProvider;
import com.marianciuc.nexifly.inventory.partner.RegistryDtos.RegistryLookupResult;
import com.sun.net.httpserver.HttpServer;

/** The HTTP adapter to integration: mapping of the registries, failure modes, identity. */
class RegistryLookupTest {

    private static final String URL = "http://integration:8089/api/v1/integration/registry-lookups";
    private static final String NIP = "7122903451";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://integration:8089");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final HttpRegistryLookupClient client = new HttpRegistryLookupClient(builder.build());
    private HttpServer http;

    @AfterEach
    void stop() {
        if (http != null) {
            http.stop(0);
        }
    }

    @Test
    void mapsLegalNameAddressRegonKrsAndVatStatus() {
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"nip\":\"" + NIP + "\"}"))
                .andRespond(withSuccess("""
                        {"mode":"MOCK","results":[
                         {"registry":"VAT_WHITELIST","status":"FOUND","mode":"MOCK","cached":false,
                          "record":{"legalName":"AGRO-POL SP. Z O.O.","statusVat":"Czynny",
                                    "address":{"street":"ul. Polna 1","postalCode":"61-001","city":"Poznan"},
                                    "ibans":["PL11"],"flags":["X"]}},
                         {"registry":"REGON","status":"FOUND","mode":"MOCK",
                          "record":{"legalName":"AGRO-POL REGON","regon":"123456785","statusVat":"Zwolniony"}},
                         {"registry":"KRS","status":"FOUND","mode":"MOCK","record":{"krs":"0000123456"}},
                         {"registry":"VIES","status":"UNAVAILABLE","mode":"MOCK","error":"timeout"}]}""",
                        MediaType.APPLICATION_JSON));

        RegistryLookupResult r = client.lookup(NIP);

        assertThat(r.result()).isEqualTo("FOUND");
        assertThat(r.mode()).isEqualTo("MOCK");
        assertThat(r.name()).isEqualTo("AGRO-POL SP. Z O.O.");
        assertThat(r.street()).isEqualTo("ul. Polna 1");
        assertThat(r.postalCode()).isEqualTo("61-001");
        assertThat(r.city()).isEqualTo("Poznan");
        assertThat(r.regon()).isEqualTo("123456785");
        assertThat(r.krs()).isEqualTo("0000123456");
        assertThat(r.vatStatus()).isEqualTo("Czynny");
        server.verify();
    }

    @Test
    void takesNameFromAnotherRegistryWhenWhiteListHasNoneAndVatStatusOnlyFromWhiteList() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"LIVE","results":[
                 {"registry":"VAT_WHITELIST","status":"NOT_FOUND","mode":"LIVE"},
                 {"registry":"REGON","status":"FOUND","mode":"LIVE",
                  "record":{"legalName":" Kowalski Jan ","regon":"111","statusVat":"Czynny",
                            "address":{"street":" ","postalCode":"","city":"Lodz"}}}]}""",
                MediaType.APPLICATION_JSON));

        RegistryLookupResult r = client.lookup(NIP);

        assertThat(r.result()).isEqualTo("FOUND");
        assertThat(r.name()).isEqualTo("Kowalski Jan");
        assertThat(r.street()).isNull();
        assertThat(r.postalCode()).isNull();
        assertThat(r.city()).isEqualTo("Lodz");
        assertThat(r.vatStatus()).isNull();
    }

    @Test
    void notFoundOnlyWhenEveryRegistryAnsweredNotFound() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"MOCK","results":[{"registry":"VAT_WHITELIST","status":"NOT_FOUND","mode":"MOCK"},
                                          {"registry":"REGON","status":"NOT_FOUND","mode":"MOCK"}]}""",
                MediaType.APPLICATION_JSON));

        RegistryLookupResult r = client.lookup(NIP);

        assertThat(r.result()).isEqualTo("NOT_FOUND");
        assertThat(r.name()).isNull();
        assertThat(r.warning()).isNull();
        assertThat(r.mode()).isEqualTo("MOCK");
    }

    @Test
    void notFoundMixedWithUnavailableIsUnavailableWithWarning() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"LIVE","results":[{"registry":"VAT_WHITELIST","status":"NOT_FOUND","mode":"LIVE"},
                                          {"registry":"REGON","status":"UNAVAILABLE","mode":"MOCK","error":"x"}]}""",
                MediaType.APPLICATION_JSON));

        RegistryLookupResult r = client.lookup(NIP);

        assertThat(r.result()).isEqualTo("UNAVAILABLE");
        assertThat(r.warning()).isEqualTo("REGISTRY_UNAVAILABLE");
        assertThat(r.mode()).isEqualTo("MOCK");
    }

    @Test
    void modeIsMockWhenAnyContributingRegistryIsMockAndLiveOnlyWhenAllAre() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"LIVE","results":[
                 {"registry":"VAT_WHITELIST","status":"FOUND","mode":"LIVE","record":{"statusVat":"Czynny"}},
                 {"registry":"REGON","status":"FOUND","mode":"MOCK","record":{"legalName":"Mock Name"}},
                 {"registry":"KRS","status":"FOUND","mode":"LIVE","record":{}}]}""", MediaType.APPLICATION_JSON));
        assertThat(client.lookup(NIP).mode()).isEqualTo("MOCK");

        server.reset();
        // the MOCK registry contributed nothing: only live data reached the view
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"LIVE","results":[
                 {"registry":"VAT_WHITELIST","status":"FOUND","mode":"LIVE",
                  "record":{"legalName":"Live Name","statusVat":"Czynny"}},
                 {"registry":"KRS","status":"FOUND","mode":"MOCK","record":{}}]}""", MediaType.APPLICATION_JSON));
        assertThat(client.lookup(NIP).mode()).isEqualTo("LIVE");
    }

    @Test
    void foundWithUnavailableWhiteListWarnsThatVatDataIsMissing() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"MOCK","results":[
                 {"registry":"VAT_WHITELIST","status":"UNAVAILABLE","mode":"MOCK","error":"timeout"},
                 {"registry":"REGON","status":"FOUND","mode":"MOCK","record":{"legalName":"Firma","regon":"1"}}]}""",
                MediaType.APPLICATION_JSON));

        RegistryLookupResult r = client.lookup(NIP);

        assertThat(r.result()).isEqualTo("FOUND");
        assertThat(r.vatStatus()).isNull();
        assertThat(r.warning()).isEqualTo("REGISTRY_UNAVAILABLE");
    }

    @Test
    void inactiveEntityWarnsAndWinsOverUnavailableWhiteList() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"MOCK","results":[
                 {"registry":"VAT_WHITELIST","status":"UNAVAILABLE","mode":"MOCK"},
                 {"registry":"REGON","status":"FOUND","mode":"MOCK","record":{"legalName":"Zamknieta","active":false}}]}""",
                MediaType.APPLICATION_JSON));

        assertThat(client.lookup(NIP).warning()).isEqualTo("ENTITY_INACTIVE");

        server.reset();
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"MOCK","results":[
                 {"registry":"REGON","status":"FOUND","mode":"MOCK","record":{"legalName":"Dziala","active":true}}]}""",
                MediaType.APPLICATION_JSON));
        assertThat(client.lookup(NIP).warning()).isNull();
    }

    @Test
    void inactiveWhiteListAloneDoesNotMeanClosedBusiness() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"MOCK","results":[
                 {"registry":"VAT_WHITELIST","status":"FOUND","mode":"MOCK",
                  "record":{"active":false,"statusVat":"Wykreslony"}},
                 {"registry":"REGON","status":"FOUND","mode":"MOCK","record":{"legalName":"Firma","active":true}}]}""",
                MediaType.APPLICATION_JSON));

        RegistryLookupResult r = client.lookup(NIP);

        assertThat(r.warning()).isNull();
        assertThat(r.vatStatus()).isEqualTo("Wykreslony");

        server.reset();
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"MOCK","results":[
                 {"registry":"VAT_WHITELIST","status":"FOUND","mode":"MOCK","record":{"active":false}},
                 {"registry":"REGON","status":"FOUND","mode":"MOCK","record":{"legalName":"Firma","active":false}}]}""",
                MediaType.APPLICATION_JSON));
        assertThat(client.lookup(NIP).warning()).isEqualTo("ENTITY_INACTIVE");
    }

    @Test
    void foundRecordWithNullAddressKeepsTheRestOfTheData() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"MOCK","results":[
                 {"registry":"REGON","status":"FOUND","mode":"MOCK","record":{"legalName":"Bez adresu","address":null}}]}""",
                MediaType.APPLICATION_JSON));

        RegistryLookupResult r = client.lookup(NIP);

        assertThat(r.result()).isEqualTo("FOUND");
        assertThat(r.name()).isEqualTo("Bez adresu");
        assertThat(r.street()).isNull();
        assertThat(r.city()).isNull();
    }

    @Test
    void malformedJsonBodyMapsToUnavailable() {
        server.expect(requestTo(URL)).andRespond(withSuccess("{\"results\": [oops", MediaType.APPLICATION_JSON));

        assertThat(client.lookup(NIP).result()).isEqualTo("UNAVAILABLE");
    }

    @Test
    void forbiddenFromIntegrationMapsToUnavailable() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        RegistryLookupResult r = client.lookup(NIP);

        assertThat(r.result()).isEqualTo("UNAVAILABLE");
        assertThat(r.warning()).isEqualTo("REGISTRY_UNAVAILABLE");
    }

    @Test
    void allUnavailableOrEmptyOrNoBodyMapsToUnavailable() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"mode":"LIVE","results":[{"registry":"REGON","status":"UNAVAILABLE","mode":"LIVE","error":"x"}]}""",
                MediaType.APPLICATION_JSON));
        assertThat(client.lookup(NIP).result()).isEqualTo("UNAVAILABLE");
        server.reset();
        server.expect(requestTo(URL)).andRespond(withSuccess("{\"mode\":\"LIVE\",\"results\":[]}",
                MediaType.APPLICATION_JSON));
        assertThat(client.lookup(NIP).result()).isEqualTo("UNAVAILABLE");
        server.reset();
        server.expect(requestTo(URL)).andRespond(withSuccess());
        assertThat(client.lookup(NIP).result()).isEqualTo("UNAVAILABLE");
    }

    @Test
    void httpFailureMapsToUnavailableWithWarning() {
        server.expect(requestTo(URL)).andRespond(withServerError());

        RegistryLookupResult r = client.lookup(NIP);

        assertThat(r.result()).isEqualTo("UNAVAILABLE");
        assertThat(r.name()).isNull();
    }

    @Test
    void sendsSystemTokenNotCallerJwt() throws Exception {
        AtomicReference<String> auth = new AtomicReference<>();
        start(0, auth);
        var jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("caller-jwt").header("alg", "none")
                .claim("sub", "caller").build();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(jwt));
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer caller-jwt");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
        RegistryLookupResult r;
        try {
            r = new HttpRegistryLookupClient(realClients().forServiceAsSystem(base())).lookup(NIP);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }

        assertThat(r.result()).isEqualTo("FOUND");
        assertThat(auth.get()).isEqualTo("Bearer system-token");
    }

    @Test
    void slowIntegrationTimesOutToUnavailable() throws Exception {
        start(1500, new AtomicReference<>());
        InternalRestClients clients = new InternalRestClients(RestClient::builder, tokens(),
                new InternalHttpProperties(Duration.ofSeconds(1), Duration.ofMillis(300)));

        assertThat(new HttpRegistryLookupClient(clients.forServiceAsSystem(base())).lookup(NIP).result())
                .isEqualTo("UNAVAILABLE");
    }

    @Test
    void missingSystemTokenMapsToUnavailable() {
        InternalTokenProvider tokens = mock(InternalTokenProvider.class);
        when(tokens.accessToken()).thenThrow(new IllegalStateException("no client secret"));
        InternalRestClients clients = new InternalRestClients(RestClient::builder, tokens,
                new InternalHttpProperties(Duration.ofSeconds(1), Duration.ofSeconds(1)));

        assertThat(new HttpRegistryLookupClient(clients.forServiceAsSystem("http://127.0.0.1:1")).lookup(NIP).result())
                .isEqualTo("UNAVAILABLE");
    }

    private static InternalTokenProvider tokens() {
        InternalTokenProvider tokens = mock(InternalTokenProvider.class);
        when(tokens.accessToken()).thenReturn("system-token");
        return tokens;
    }

    private static InternalRestClients realClients() {
        return new InternalRestClients(RestClient::builder, tokens(),
                new InternalHttpProperties(Duration.ofSeconds(5), Duration.ofSeconds(5)));
    }

    private String base() {
        return "http://127.0.0.1:" + http.getAddress().getPort();
    }

    private void start(int delayMs, AtomicReference<String> auth) throws Exception {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/api/v1/integration/registry-lookups", ex -> {
            auth.set(ex.getRequestHeaders().getFirst("Authorization"));
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = ("{\"mode\":\"MOCK\",\"results\":[{\"registry\":\"REGON\",\"status\":\"FOUND\","
                    + "\"record\":{\"legalName\":\"X\"}}]}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            try {
                ex.sendResponseHeaders(200, body.length);
                ex.getResponseBody().write(body);
            } catch (java.io.IOException ignored) {
                // client gave up
            } finally {
                ex.close();
            }
        });
        http.start();
    }
}
