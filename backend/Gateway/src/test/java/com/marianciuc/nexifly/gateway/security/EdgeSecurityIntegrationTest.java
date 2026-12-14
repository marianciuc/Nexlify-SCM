package com.marianciuc.nexifly.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * T-GW-01/02/03 (vault 31 §8, ADR-005): header stripping, opaque → {@code Bearer <session JWT>}, 401 without/with a
 * bad token, routing of every
 * prefix to its owner (incl. the specific overrides), encoded slashes, closed actuator. Downstream services are
 * tiny JDK HTTP servers that echo what they received; Redis is mocked.
 */
@SpringBootTest(classes = GatewayApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "15000")
@ActiveProfiles("test")
class EdgeSecurityIntegrationTest {

    private static final String TOKEN = "opq_acc_valid-token";
    private static final String LEGACY_TOKEN = "opq_acc_session-without-jwt";
    /** Opaque to the gateway: it never parses or verifies the JWT, services do. */
    private static final String SESSION_JWT = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJ1c2VyX2lkIjoiMTAwMDAwMDAifQ.c2ln";
    private static final String SESSION = """
            {"sessionId":"s1","userId":"10000000-0000-0000-0000-000000000012","email":"purchaser@baltyk.pl",
             "firstName":"Joanna","lastName":"Wiśniewska","companyId":"00000000-0000-0000-0000-000000000010",
             "companyName":"Hurtownia Bałtyk","roles":["PURCHASER"],"companyCapabilities":["BUY"],
             "securityScopes":["MOD_001_001"],"environment":"development","keycloakJwt":"%s",
             "device":null,"createdAt":"2026-11-26T10:00:00Z","keycloakSessionId":"kc-sid-1"}""".formatted(SESSION_JWT);
    private static final String LEGACY_SESSION = """
            {"sessionId":"s0","userId":"10000000-0000-0000-0000-000000000012","roles":["PURCHASER"]}""";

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
        when(ops.get(eq("opaque:access:" + LEGACY_TOKEN))).thenReturn(Mono.just(LEGACY_SESSION));
        tokens(1L, 39L);
    }

    /** RedisRateLimiter's Lua script answers {@code [allowed (1|0), tokens left]}. */
    @SuppressWarnings("unchecked")
    private void tokens(long allowed, long left) {
        Mockito.doReturn(Flux.just(java.util.List.of(allowed, left)))
                .when(redis).execute(any(RedisScript.class), anyList(), anyList());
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
    void opaqueTokenIsReplacedBySessionJwtAndSpoofedHeadersAreStripped() throws Exception {
        Map<String, Object> seen = call(web.get().uri("/api/v1/companies/me")
                .header("Authorization", "Bearer " + TOKEN)
                .header("X-User-Id", "99999999-9999-9999-9999-999999999999")
                .header("X-User-Whatever", "x")
                .header("X-Tenant-Id", "00000000-0000-0000-0000-000000000020")
                .header("X-User-Roles", "PLATFORM_ADMIN")
                .header("X-Company-Capabilities", "PLATFORM")
                .header("X-Acting-Company-Id", "00000000-0000-0000-0000-000000000020")
                .header("X-Environment", "production")
                .header("X-Auth-Token-Type", "jwt")
                .header("X-Internal-Auth", "forged"));
        Map<String, String> h = headers(seen);
        assertThat(seen.get("service")).isEqualTo("users");
        assertThat(h.get("authorization")).isEqualTo("Bearer " + SESSION_JWT);
        assertThat(h.get("x-correlation-id")).hasSize(36);
        assertThat(h).doesNotContainKeys("x-user-id", "x-user-whatever", "x-tenant-id", "x-user-roles",
                "x-company-capabilities", "x-acting-company-id", "x-environment", "x-auth-token-type",
                "x-internal-auth", "x-user-email");
    }

    @Test
    void corsExposesContentDispositionSoDownloadsKeepTheFileNameOfTheServer() {
        web.get().uri("/api/v1/billing/invoices/x/xml").header("Authorization", "Bearer " + TOKEN)
                .header("Origin", "http://localhost:3000").exchange()
                .expectHeader().value("Access-Control-Expose-Headers", exposed -> assertThat(exposed)
                        .contains("Content-Disposition", "Idempotency-Replayed", "X-Export-Truncated"));
    }

    @Test
    void sessionWithoutJwtIsTreatedAsExpired() {
        web.get().uri("/api/v1/orders").header("Authorization", "Bearer " + LEGACY_TOKEN).exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("AUTH_SESSION_EXPIRED");
    }

    @Test
    void publicLoginPassesWithoutTokenAndStillStripsSpoofedHeaders() throws Exception {
        Map<String, Object> seen = call(web.post().uri("/api/v1/auth/login")
                .header("X-User-Id", "99999999-9999-9999-9999-999999999999")
                .header("X-Internal-Auth", "forged")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}"));
        Map<String, String> h = headers(seen);
        assertThat(seen.get("service")).isEqualTo("users");
        assertThat(h).doesNotContainKeys("x-user-id", "x-internal-auth", "x-tenant-id", "authorization");
    }

    @Test
    void publicPathNeverForwardsAClientTokenItCannotResolve() throws Exception {
        Map<String, Object> stale = call(web.post().uri("/api/v1/auth/refresh")
                .header("Authorization", "Bearer opq_acc_expired")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}"));
        assertThat(headers(stale)).doesNotContainKey("authorization");
        Map<String, Object> jwt = call(web.post().uri("/api/v1/auth/login")
                .header("Authorization", "Bearer eyJhbGciOiJub25lIn0.e30.")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}"));
        assertThat(headers(jwt)).doesNotContainKey("authorization");
    }

    @Test
    void logoutWithValidSessionForwardsTheSessionJwt() throws Exception {
        Map<String, Object> seen = call(web.get().uri("/api/v1/auth/logout").header("Authorization", "Bearer " + TOKEN));
        assertThat(headers(seen).get("authorization")).isEqualTo("Bearer " + SESSION_JWT);
    }

    @Test
    void planCatalogueIsPublicAndRoutedToUsers() throws Exception {
        Map<String, Object> seen = call(web.get().uri("/api/v1/plans"));
        assertThat(seen.get("service")).isEqualTo("users");
        assertThat(headers(seen)).doesNotContainKeys("x-user-id", "authorization");
    }

    @Test
    void planCatalogueIsPublicForGetOnly() {
        web.post().uri("/api/v1/plans").contentType(MediaType.APPLICATION_JSON).bodyValue("{}").exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void internalPlanUsageIsNeverForwardedFromOutside() {
        String path = "/api/v1/internal/inventory/plan-usage/00000000-0000-0000-0000-000000000010";
        // no route matches /api/v1/internal/**: 404 with and without a session, the inventory stub is never reached
        web.get().uri(path).exchange().expectStatus().isNotFound();
        web.get().uri(path).header("Authorization", "Bearer " + TOKEN).exchange().expectStatus().isNotFound();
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
        expected.put("/api/v1/plans", "users");
        expected.put("/api/v1/inventory/plan-usage", "inventory");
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

    // ------------------------------------------------------------------------------------ rate limit (T-GW-05)

    @Test
    void overTheLimitIs429RateLimitedProblemWithRetryAfter() {
        tokens(0L, 0L);
        web.get().uri("/api/v1/orders").header("Authorization", "Bearer " + TOKEN).exchange()
                .expectStatus().isEqualTo(429)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().valueEquals("Retry-After", "1")
                .expectHeader().exists("X-Correlation-Id")
                .expectBody()
                .jsonPath("$.code").isEqualTo("RATE_LIMITED")
                .jsonPath("$.status").isEqualTo(429)
                .jsonPath("$.correlationId").value(id -> assertThat((String) id).hasSize(36));
    }

    @Test
    @SuppressWarnings("unchecked")
    void bucketKeyIsTheSessionUserNeverTheClientTenantHeader() throws Exception {
        call(web.get().uri("/api/v1/orders").header("Authorization", "Bearer " + TOKEN)
                .header("X-Tenant-Id", "00000000-0000-0000-0000-000000000020"));
        ArgumentCaptor<java.util.List<String>> keys = ArgumentCaptor.forClass(java.util.List.class);
        Mockito.verify(redis, Mockito.atLeastOnce()).execute(any(RedisScript.class), keys.capture(), anyList());
        assertThat(keys.getValue().getFirst())
                .contains("{nexlify-user.user:10000000-0000-0000-0000-000000000012}")
                .doesNotContain("00000000-0000-0000-0000-000000000020");
    }

    @Test
    void unauthenticatedProtectedCallIs401BeforeTheLimiter() {
        tokens(0L, 0L);
        web.get().uri("/api/v1/orders").exchange().expectStatus().isUnauthorized();
    }

    // ------------------------------------------------------------------------------------ edge surface

    @Test
    void actuatorIsClosedExceptHealth() {
        web.get().uri("/actuator/env").exchange().expectStatus().value(s -> assertThat(s).isIn(401, 403, 404));
        web.get().uri("/actuator/health").exchange().expectStatus().isOk();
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
