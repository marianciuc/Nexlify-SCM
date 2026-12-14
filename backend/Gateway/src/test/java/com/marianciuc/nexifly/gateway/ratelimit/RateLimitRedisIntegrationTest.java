package com.marianciuc.nexifly.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marianciuc.nexifly.gateway.GatewayApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * T-GW-05 / T-SEC-06 against a real Redis (the Lua token bucket of {@code RedisRateLimiter}): after the burst the
 * gateway answers 429 {@code RATE_LIMITED} problem+json with {@code Retry-After}; buckets are per user (session) and,
 * without a session, per client IP; client {@code X-Tenant-Id} does not open a new bucket.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = GatewayApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "nexlify.gateway.rate-limit.user.replenish-rate=1",
                "nexlify.gateway.rate-limit.user.burst-capacity=3",
                "nexlify.gateway.rate-limit.user.requested-tokens=1"})
@AutoConfigureWebTestClient(timeout = "15000")
@ActiveProfiles("test")
class RateLimitRedisIntegrationTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);

    static final DisposableServer BACKEND = HttpServer.create().host("localhost").port(0)
            .handle((req, res) -> res.header("Content-Type", "application/json").sendString(reactor.core.publisher.Mono.just("{}")))
            .bindNow();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
        for (String env : List.of("USER_SERVICE_URL", "ORDER_SERVICE_URL")) {
            registry.add(env, () -> "http://localhost:" + BACKEND.port());
        }
    }

    @AfterAll
    static void stop() {
        BACKEND.disposeNow();
    }

    @Autowired
    WebTestClient web;

    @Autowired
    ReactiveStringRedisTemplate redis;

    @Test
    void userBucketIsExhaustedAfterTheBurstAndAnswers429Problem() throws Exception {
        String alice = session("10000000-0000-0000-0000-0000000000a1");
        String bob = session("10000000-0000-0000-0000-0000000000b2");

        // The bucket refills one token per second. Sequential calls on a slow runner never empty it, so the burst
        // goes out together and is counted in the same Redis second.
        int burst = 3;
        int total = burst + 3;
        String correlationId = UUID.randomUUID().toString();
        List<EntityExchangeResult<byte[]>> results = burst(alice, correlationId, total);

        long allowed = results.stream().filter(r -> r.getStatus().value() == 200).count();
        List<EntityExchangeResult<byte[]>> limited = results.stream()
                .filter(r -> r.getStatus().value() == 429).toList();
        // A second boundary while the burst is in flight can add one token.
        assertThat(allowed).isBetween(1L, (long) burst + 1);
        assertThat(limited).isNotEmpty();

        EntityExchangeResult<byte[]> denied = limited.get(0);
        assertThat(denied.getResponseHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .isTrue();
        assertThat(denied.getResponseHeaders().getFirst("Retry-After")).isEqualTo("1");
        assertThat(denied.getResponseHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("0");
        JsonNode body = new ObjectMapper().readTree(denied.getResponseBody());
        assertThat(body.path("status").asInt()).isEqualTo(429);
        assertThat(body.path("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(body.path("correlationId").asText()).isEqualTo(correlationId);
        assertThat(new String(denied.getResponseBody(), StandardCharsets.UTF_8)).isNotBlank();

        // another user has an own bucket
        web.get().uri("/api/v1/orders").header("Authorization", "Bearer " + bob).exchange().expectStatus().isOk();
    }

    private List<EntityExchangeResult<byte[]>> burst(String token, String correlationId, int total) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(total);
        try {
            List<Callable<EntityExchangeResult<byte[]>>> calls = new ArrayList<>();
            for (int i = 0; i < total; i++) {
                calls.add(() -> web.get().uri("/api/v1/orders")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Tenant-Id", UUID.randomUUID().toString())
                        .header("X-Correlation-Id", correlationId)
                        .exchange()
                        .expectBody(byte[].class)
                        .returnResult());
            }
            List<EntityExchangeResult<byte[]>> results = new ArrayList<>();
            for (Future<EntityExchangeResult<byte[]>> future : pool.invokeAll(calls)) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void anonymousCallsAreLimitedPerIpAndRecoverAfterRetryAfter() throws Exception {
        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            statuses.add(web.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                    .exchange().returnResult(String.class).getStatus().value());
        }
        assertThat(statuses).contains(429);
        Thread.sleep(Duration.ofMillis(1500));
        web.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange().expectStatus().isOk();
    }

    private String session(String userId) {
        String token = "opq_acc_" + UUID.randomUUID();
        String json = "{\"userId\":\"" + userId + "\",\"roles\":[\"PURCHASER\"],\"keycloakJwt\":\"eyJ.e30.sig\"}";
        redis.opsForValue().set("opaque:access:" + token, json).block();
        return token;
    }
}
