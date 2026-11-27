package com.marianciuc.nexifly.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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
    void userBucketIsExhaustedAfterTheBurstAndAnswers429Problem() {
        String alice = session("10000000-0000-0000-0000-0000000000a1");
        String bob = session("10000000-0000-0000-0000-0000000000b2");

        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            statuses.add(web.get().uri("/api/v1/orders").header("Authorization", "Bearer " + alice)
                    .header("X-Tenant-Id", UUID.randomUUID().toString())
                    .exchange().returnResult(String.class).getStatus().value());
        }
        assertThat(statuses.subList(0, 3)).containsOnly(200);
        assertThat(statuses.get(4)).isEqualTo(429);

        String correlationId = UUID.randomUUID().toString();
        EntityExchangeResult<byte[]> limited = web.get().uri("/api/v1/orders")
                .header("Authorization", "Bearer " + alice).header("X-Correlation-Id", correlationId)
                .exchange()
                .expectStatus().isEqualTo(429)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().valueEquals("Retry-After", "1")
                .expectHeader().valueEquals("X-RateLimit-Remaining", "0")
                .expectBody()
                .jsonPath("$.status").isEqualTo(429)
                .jsonPath("$.code").isEqualTo("RATE_LIMITED")
                .jsonPath("$.correlationId").isEqualTo(correlationId)
                .returnResult();
        assertThat(limited.getResponseBody()).isNotEmpty();

        // another user has an own bucket
        web.get().uri("/api/v1/orders").header("Authorization", "Bearer " + bob).exchange().expectStatus().isOk();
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
