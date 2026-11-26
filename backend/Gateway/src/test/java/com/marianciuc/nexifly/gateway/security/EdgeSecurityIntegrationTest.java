package com.marianciuc.nexifly.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marianciuc.nexifly.gateway.GatewayApplication;
import com.marianciuc.nexifly.gateway.config.GatewaySecurityProperties;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.mockito.Mockito;
import reactor.core.publisher.Mono;

/**
 * T-GW-01/02/03 (vault 31 §8): header stripping and injection, 401 without/with a bad token, routing of every
 * prefix to its owner (incl. the specific overrides), encoded slashes, closed actuator. Downstream services are
 * tiny JDK HTTP servers that echo what they received; Redis is mocked.
 */
@SpringBootTest(classes = GatewayApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "15000")
@ActiveProfiles("test")
class EdgeSecurityIntegrationTest {

    private static final String TOKEN = "opq_acc_valid-token";
    private static final String SESSION = """
            {"sessionId":"s1","userId":"10000000-0000-0000-0000-000000000012","email":"purchaser@baltyk.pl",
             "firstName":"Joanna","lastName":"Wiśniewska","companyId":"00000000-0000-0000-0000-000000000010",
             "companyName":"Hurtownia Bałtyk","roles":["PURCHASER"],"companyCapabilities":["BUY"],
             "securityScopes":["MOD_001_001"],"environment":"development"}""";

    private static final Map<String, DisposableServer> SERVERS = new ConcurrentHashMap<>();
    private static final ObjectMapper JSON = new ObjectMapper();

    static {
        for (String name : new String[] {"users", "orders", "inventory", "logistics", "billing", "notification",
                "analytics", "rfq", "integration"}) {
            SERVERS.put(name, echo(name));
        }
    }

    @DynamicPropertySource
    static void downstream(DynamicPropertyRegistry registry) {
        Map<String, String> env = Map.of("USER_SERVICE_URL", "users", "ORDER_SERVICE_URL", "orders",
                "INVENTORY_SERVICE_URL", "inventory", "LOGISTICS_SERVICE_URL", "logistics", "BILLING_SERVICE_URL", "billing",
                "NOTIFICATION_SERVICE_URL", "notification", "ANALYTICS_SERVICE_URL", "analytics", "RFQ_SERVICE_URL", "rfq",
                "INTEGRATION_SERVICE_URL", "integration");
        env.forEach((key, name) -> registry.add(key,
                () -> "http://localhost:" + SERVERS.get(name).port()));
    }

    @AfterAll
    static void stop() {
        SERVERS.values().forEach(DisposableServer::disposeNow);
    }

    @Autowired
    private WebTestClient web;

    @org.springframework.boot.test.web.server.LocalServerPort
    private int port;

    @MockitoBean
    private ReactiveStringRedisTemplate redis;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void redisStub() {
        ReactiveValueOperations<String, String> ops = Mockito.mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenReturn(Mono.empty());
        when(ops.get(eq("opaque:access:" + TOKEN))).thenReturn(Mono.just(SESSION));
    }

    // ------------------------------------------------------------------------------------ authentication

    @Test
    void protectedPathWithoutTokenIs401Problem() {
        web.get().uri("/api/v1/companies/me").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("AUTH_TOKEN_MISSING");
    }

    @Test
    void jwtIsRejected() {
        web.get().uri("/api/v1/orders").header("Authorization", "Bearer eyJhbGciOiJSUzI1NiJ9.e30.sig").exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("AUTH_TOKEN_INVALID");
    }

    @Test
    void unknownOpaqueTokenIs401() {
        web.get().uri("/api/v1/orders").header("Authorization", "Bearer opq_acc_unknown").exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("AUTH_SESSION_EXPIRED");
    }

    @Test
    void spoofedIdentityHeadersAreReplacedBySessionIdentityAndSigned() throws Exception {
        Map<String, Object> seen = call(web.get().uri("/api/v1/companies/me")
                .header("Authorization", "Bearer " + TOKEN)
                .header("X-User-Id", "99999999-9999-9999-9999-999999999999")
                .header("X-Tenant-Id", "00000000-0000-0000-0000-000000000020")
                .header("X-User-Roles", "PLATFORM_ADMIN")
                .header("X-Company-Capabilities", "PLATFORM")
                .header("X-Internal-Auth", "forged"));
        Map<String, String> h = headers(seen);
        assertThat(seen.get("service")).isEqualTo("users");
        assertThat(h.get("x-user-id")).isEqualTo("10000000-0000-0000-0000-000000000012");
        assertThat(h.get("x-tenant-id")).isEqualTo("00000000-0000-0000-0000-000000000010");
        assertThat(h.get("x-user-roles")).isEqualTo("PURCHASER");
        assertThat(h.get("x-company-capabilities")).isEqualTo("BUY");
        assertThat(h.get("x-correlation-id")).hasSize(36);
        String sig = h.get("x-internal-auth");
        long ts = Long.parseLong(sig.split("\\.")[1]);
        assertThat(sig).isEqualTo(InternalAuthSigner.sign("test-secret", h.get("x-user-id"), h.get("x-tenant-id"),
                h.get("x-user-roles"), h.get("x-company-capabilities"), ts));
    }

    @Test
    void publicLoginPassesWithoutTokenAndStillStripsSpoofedHeaders() throws Exception {
        Map<String, Object> seen = call(web.post().uri("/api/v1/auth/login")
                .header("X-User-Id", "99999999-9999-9999-9999-999999999999")
                .header("X-Internal-Auth", "forged")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}"));
        Map<String, String> h = headers(seen);
        assertThat(seen.get("service")).isEqualTo("users");
        assertThat(h).doesNotContainKeys("x-user-id", "x-internal-auth", "x-tenant-id");
    }

    @Test
    void authMeIsNotPublic() {
        web.get().uri("/api/v1/auth/me").exchange().expectStatus().isUnauthorized();
    }

    // ------------------------------------------------------------------------------------ routing

    @Test
    void everyPrefixReachesItsOwner() throws Exception {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("/api/v1/orders/o-1/payments", "billing");
        expected.put("/api/v1/companies/me/credit-profile", "billing");
        expected.put("/api/v1/platform/finance/summary", "billing");
        expected.put("/api/v1/risk/companies", "analytics");
        expected.put("/api/v1/risk/reviews", "orders");
        expected.put("/api/v1/platform/staff", "users");
        expected.put("/api/v1/verification/cases", "users");
        expected.put("/api/v1/admin/companies", "users");
        expected.put("/api/v1/audit/entries", "users");
        expected.put("/api/v1/orders", "orders");
        expected.put("/api/v1/checkout/quote", "orders");
        expected.put("/api/v1/disputes", "orders");
        expected.put("/api/v1/catalog/offers", "inventory");
        expected.put("/api/v1/seller/markup-rules:reprice", "inventory");
        expected.put("/api/v1/pricing/agreements", "inventory");
        expected.put("/api/v1/warehouses", "inventory");
        expected.put("/api/v1/fulfillment/orders", "inventory");
        expected.put("/api/v1/dock-slots/today", "logistics");
        expected.put("/api/v1/inventory/stock", "inventory");
        expected.put("/api/v1/logistics/shipments/o-1/tracking", "logistics");
        expected.put("/api/v1/geo/geocode", "logistics");
        expected.put("/api/v1/billing/invoices", "billing");
        expected.put("/api/v1/payments/p-1", "billing");
        expected.put("/api/v1/notifications", "notification");
        expected.put("/api/v1/analytics/buyer/dashboard", "analytics");
        expected.put("/api/v1/rfq", "rfq");
        expected.put("/api/v1/integrations/summary", "integration");
        expected.put("/api/v1/integration/registry-checks", "integration");
        expected.put("/api/v1/imports", "integration");
        expected.put("/api/v1/webhooks", "integration");
        expected.put("/api/v1/exports", "integration");
        for (Map.Entry<String, String> e : expected.entrySet()) {
            Map<String, Object> seen;
            try {
                seen = call(web.get().uri(e.getKey()).header("Authorization", "Bearer " + TOKEN));
            } catch (Throwable t) {
                throw new AssertionError("routing " + e.getKey() + ": " + t.getMessage(), t);
            }
            assertThat(seen.get("service")).as(e.getKey()).isEqualTo(e.getValue());
        }
    }

    @Test
    void encodedSlashesAreForwardedUnchanged() throws Exception {
        Map<String, Object> seen = call(web.get().uri(java.net.URI.create("http://localhost:" + port + "/api/v1/disputes/SPR%2F2026%2F11%2F0007"))
                .header("Authorization", "Bearer " + TOKEN));
        assertThat(seen.get("service")).isEqualTo("orders");
        assertThat(seen.get("path")).isEqualTo("/api/v1/disputes/SPR%2F2026%2F11%2F0007");
    }

    // ------------------------------------------------------------------------------------ edge surface

    @Test
    void actuatorIsClosedExceptHealth() {
        web.get().uri("/actuator/env").exchange().expectStatus().value(s -> assertThat(s).isIn(401, 403, 404));
        web.get().uri("/actuator/health").exchange().expectStatus().isOk();
    }

    @Test
    void missingSecretFailsClosed() {
        assertThatThrownBy(() -> new GatewaySecurityProperties(" ")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void signerMatchesCommonsTestVector() {
        assertThat(InternalAuthSigner.sign("test-secret", "11111111-1111-1111-1111-111111111111",
                "00000000-0000-0000-0000-000000000010", "PURCHASER", "BUY", 1700000000L))
                .isEqualTo("v1.1700000000.5XxeNbZn_QMDnfmElhIR8LR6qCQ-2hRCX-GqyWSmcRw");
    }

    // ------------------------------------------------------------------------------------ helpers

    @SuppressWarnings("unchecked")
    private static Map<String, Object> call(WebTestClient.RequestHeadersSpec<?> spec) throws Exception {
        byte[] body = spec.exchange().expectStatus().isOk().expectBody().returnResult().getResponseBody();
        return JSON.readValue(body, Map.class);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> headers(Map<String, Object> seen) {
        return (Map<String, String>) seen.get("headers");
    }

    private static DisposableServer echo(String name) {
        return HttpServer.create().host("localhost").port(0)
                .handle((req, res) -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("service", name);
                    String uri = req.uri();
                    out.put("path", uri.contains("?") ? uri.substring(0, uri.indexOf('?')) : uri);
                    Map<String, String> headers = new LinkedHashMap<>();
                    req.requestHeaders().forEach(e -> headers.merge(e.getKey().toLowerCase(), e.getValue(), (a, b) -> a + "," + b));
                    out.put("headers", headers);
                    try {
                        return res.header("Content-Type", "application/json")
                                .sendString(Mono.just(JSON.writeValueAsString(out))).then();
                    } catch (IOException e) {
                        return Mono.error(e);
                    }
                })
                .bindNow();
    }

    static String utf8(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }
}
