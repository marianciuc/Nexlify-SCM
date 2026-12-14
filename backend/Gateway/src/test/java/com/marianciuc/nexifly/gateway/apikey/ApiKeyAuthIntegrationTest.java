package com.marianciuc.nexifly.gateway.apikey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marianciuc.nexifly.gateway.GatewayApplication;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.data.redis.core.ReactiveHashOperations;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * WS-0b: {@code Authorization: ApiKey} / {@code X-Api-Key} at the edge. Redis is mocked (the entry integration would
 * have written), the downstream is an echo server, the forwarded JWT is verified with the public key.
 */
@SpringBootTest(classes = GatewayApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "15000")
@ActiveProfiles("test")
class ApiKeyAuthIntegrationTest {

    static final String KEY = "nx_live_" + "a".repeat(32);
    static final String REVOKED = "nx_live_" + "r".repeat(32);
    static final String NO_PLAN = "nx_live_" + "p".repeat(32);
    static final String CONNECTION = "00000000-0000-0000-0000-0000000000c1";
    static final String COMPANY = "00000000-0000-0000-0000-000000000020";
    static final ObjectMapper JSON = new ObjectMapper();
    static final KeyPair KEYS = generate();
    static final DisposableServer INTEGRATION = echo();

    static KeyPair generate() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            return g.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("INTEGRATION_SERVICE_URL", () -> "http://localhost:" + INTEGRATION.port());
        registry.add("nexlify.gateway.api-key.signing-key",
                () -> Base64.getEncoder().encodeToString(KEYS.getPrivate().getEncoded()));
    }

    @AfterAll
    static void stop() {
        INTEGRATION.disposeNow();
    }

    @Autowired
    WebTestClient web;
    @MockitoBean
    ReactiveStringRedisTemplate redis;
    ReactiveHashOperations<String, Object, Object> hash;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void redisStub() {
        ReactiveValueOperations<String, String> ops = Mockito.mock(ReactiveValueOperations.class);
        hash = Mockito.mock(ReactiveHashOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(redis.opsForHash()).thenReturn((ReactiveHashOperations) hash);
        when(hash.put(anyString(), any(), any())).thenReturn(Mono.just(true));
        when(ops.get(anyString())).thenReturn(Mono.empty());
        when(ops.get(eq("apikey:v1:" + ApiKeyAuthGlobalFilter.sha256(KEY)))).thenReturn(Mono.just(entry(true)));
        when(ops.get(eq("apikey:v1:" + ApiKeyAuthGlobalFilter.sha256(NO_PLAN)))).thenReturn(Mono.just(entry(false)));
        when(ops.get(eq("apikey:v1:" + ApiKeyAuthGlobalFilter.sha256(REVOKED)))).thenReturn(Mono.empty());
        Mockito.doReturn(Flux.just(List.of(1L, 599L))).when(redis).execute(any(RedisScript.class), anyList(), anyList());
    }

    static String entry(boolean api) {
        return """
                {"connectionId":"%s","companyId":"%s","name":"ERP","scopes":["OFFERS"],"capabilities":["SELL"],
                 "rateLimitPerMinute":600,"featureApi":%s}""".formatted(CONNECTION, COMPANY, api);
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> ok(WebTestClient.RequestHeadersSpec<?> spec) throws Exception {
        byte[] body = spec.exchange().expectStatus().isOk().expectBody().returnResult().getResponseBody();
        return JSON.readValue(body, Map.class);
    }

    @SuppressWarnings("unchecked")
    static Map<String, String> headers(Map<String, Object> seen) {
        return (Map<String, String>) seen.get("headers");
    }

    @Test
    void authorizationApiKeyBecomesASignedJwtForTheOwningCompany() throws Exception {
        Map<String, Object> seen = ok(web.get().uri("/api/v1/imports")
                .header("Authorization", "ApiKey " + KEY)
                .header("X-User-Id", "99999999-9999-9999-9999-999999999999")
                .header("X-Tenant-Id", "00000000-0000-0000-0000-000000000099")
                .header("X-Acting-Company-Id", "00000000-0000-0000-0000-000000000099"));

        Map<String, String> h = headers(seen);
        assertThat(h).doesNotContainKeys("x-user-id", "x-tenant-id", "x-acting-company-id", "x-api-key");
        assertThat(h.get("authorization")).startsWith("Bearer ey").doesNotContain(KEY);
        SignedJWT jwt = SignedJWT.parse(h.get("authorization").substring(7));
        assertThat(jwt.verify(new ECDSAVerifier((ECPublicKey) KEYS.getPublic()))).isTrue();
        var c = jwt.getJWTClaimsSet();
        assertThat(c.getIssuer()).isEqualTo("nexlify-gateway-api-key");
        assertThat(c.getStringClaim("user_id")).isEqualTo(CONNECTION);
        assertThat(c.getStringClaim("company_id")).isEqualTo(COMPANY);
        assertThat(c.getJSONObjectClaim("realm_access").get("roles")).isEqualTo(List.of("INTEGRATION_CLIENT"));
        assertThat(c.getStringListClaim("capabilities")).containsExactly("SELL");
        assertThat(c.getExpirationTime().getTime() - c.getIssueTime().getTime()).isEqualTo(60_000L);
        verify(hash).put(eq("apikey:lastused"), eq(CONNECTION), any());
    }

    @Test
    void xApiKeyHeaderWorksAndIsNeverForwarded() throws Exception {
        Map<String, Object> seen = ok(web.get().uri("/api/v1/exports").header("X-Api-Key", KEY));
        assertThat(headers(seen)).doesNotContainKey("x-api-key");
        assertThat(headers(seen).get("authorization")).startsWith("Bearer ey");
    }

    @Test
    void importPostIsAllowedAndExportPostIsNot() throws Exception {
        Map<String, Object> seen = ok(web.post().uri("/api/v1/imports").header("Authorization", "ApiKey " + KEY)
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}"));
        assertThat(seen.get("path")).isEqualTo("/api/v1/imports");
        web.post().uri("/api/v1/exports").header("Authorization", "ApiKey " + KEY)
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}").exchange()
                .expectStatus().isForbidden().expectBody().jsonPath("$.code").isEqualTo("API_KEY_SCOPE_DENIED");
    }

    @Test
    void anApiKeyCannotReachCompanyAdminApisOrOtherDomains() {
        for (String path : new String[] {"/api/v1/integrations/connections", "/api/v1/orders", "/api/v1/companies/me",
                "/api/v1/auth/login"}) {
            web.get().uri(path).header("Authorization", "ApiKey " + KEY).exchange()
                    .expectStatus().isForbidden().expectBody().jsonPath("$.code").isEqualTo("API_KEY_SCOPE_DENIED");
        }
    }

    @Test
    void unknownRevokedAndMalformedKeysAre401WithoutForwarding() {
        for (String key : new String[] {REVOKED, "nx_live_zzz", "garbage", "nx_live_" + "x".repeat(200)}) {
            web.get().uri("/api/v1/imports").header("Authorization", "ApiKey " + key).exchange()
                    .expectStatus().isUnauthorized()
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                    .expectBody().jsonPath("$.code").isEqualTo("API_KEY_INVALID");
        }
    }

    @Test
    void companyWithoutThePlanFeatureIs402() {
        web.get().uri("/api/v1/imports").header("Authorization", "ApiKey " + NO_PLAN).exchange()
                .expectStatus().isEqualTo(402).expectBody().jsonPath("$.code").isEqualTo("FEATURE_NOT_IN_PLAN");
        verify(hash, never()).put(anyString(), any(), any());
    }

    @Test
    void redisFailureIs503NotAnOpenDoor() {
        ReactiveValueOperations<String, String> ops = redis.opsForValue();
        when(ops.get(anyString())).thenReturn(Mono.error(new IllegalStateException("redis down")));
        web.get().uri("/api/v1/imports").header("Authorization", "ApiKey " + KEY).exchange()
                .expectStatus().isEqualTo(503).expectBody().jsonPath("$.code").isEqualTo("AUTH_UNAVAILABLE");
    }

    @Test
    void sessionBearerStillGoesThroughTheOpaqueFilterAndAnXApiKeyNextToItIsDropped() throws Exception {
        web.get().uri("/api/v1/imports").header("Authorization", "Bearer opq_acc_unknown").header("X-Api-Key", KEY)
                .exchange().expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("AUTH_SESSION_EXPIRED");
    }

    @Test
    void withoutCredentialsNothingChanges() {
        web.get().uri("/api/v1/imports").exchange().expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("AUTH_TOKEN_MISSING");
    }

    @Test
    void apiKeyUsesItsOwnRateLimitBucketPerConnection() throws Exception {
        Mockito.doReturn(Flux.just(List.of(0L, 0L))).when(redis).execute(any(RedisScript.class), anyList(), anyList());
        web.get().uri("/api/v1/exports").header("Authorization", "ApiKey " + KEY).exchange()
                .expectStatus().isEqualTo(429).expectBody().jsonPath("$.code").isEqualTo("RATE_LIMITED");
    }

    private static DisposableServer echo() {
        return HttpServer.create().host("localhost").port(0).handle((req, res) -> {
            Map<String, Object> out = new LinkedHashMap<>();
            String uri = req.uri();
            out.put("path", uri.contains("?") ? uri.substring(0, uri.indexOf('?')) : uri);
            Map<String, String> headers = new LinkedHashMap<>();
            req.requestHeaders().forEach(e -> headers.merge(e.getKey().toLowerCase(), e.getValue(), (a, b) -> a + "," + b));
            out.put("headers", headers);
            try {
                return res.header("Content-Type", "application/json").sendString(Mono.just(JSON.writeValueAsString(out))).then();
            } catch (IOException e) {
                return Mono.error(e);
            }
        }).bindNow();
    }
}
