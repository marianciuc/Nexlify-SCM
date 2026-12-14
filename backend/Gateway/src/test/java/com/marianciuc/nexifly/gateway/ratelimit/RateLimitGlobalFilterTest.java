package com.marianciuc.nexifly.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marianciuc.nexifly.gateway.domain.SessionData;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

/** T-SEC-06 unit level: policy choice, key choice, 429 problem+json with Retry-After, pass-through cases. */
class RateLimitGlobalFilterTest {

    private static final UUID USER = UUID.fromString("10000000-0000-0000-0000-000000000012");

    @SuppressWarnings("unchecked")
    private final RateLimiter<Object> limiter = mock(RateLimiter.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RateLimitProperties props = new RateLimitProperties(true,
            new RateLimitProperties.Policy(20, 40, 1), new RateLimitProperties.Policy(1, 60, 12),
            List.of("/api/v1/imports", "/api/v1/imports/**", "/api/v1/orders/imports"),
            new RateLimitProperties.Policy(10, 600, 1));
    private final RateLimitGlobalFilter filter = new RateLimitGlobalFilter(limiter, new RateLimitKeyResolver(), props, meters);

    private final AtomicBoolean passed = new AtomicBoolean();
    private final GatewayFilterChain chain = ex -> {
        passed.set(true);
        return Mono.empty();
    };

    @Test
    void allowedRequestPassesAndCarriesRateLimitHeaders() {
        when(limiter.isAllowed(eq(RateLimitGlobalFilter.USER_POLICY), anyString()))
                .thenReturn(Mono.just(new RateLimiter.Response(true, Map.of("X-RateLimit-Remaining", "39"))));
        MockServerWebExchange ex = exchange(MockServerHttpRequest.get("/api/v1/orders"));

        filter.filter(ex, chain).block();

        assertThat(passed).isTrue();
        assertThat(ex.getResponse().getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("39");
    }

    @Test
    void overTheLimitIs429ProblemWithRetryAfterAndMetric() throws Exception {
        when(limiter.isAllowed(anyString(), anyString()))
                .thenReturn(Mono.just(new RateLimiter.Response(false, Map.of("X-RateLimit-Remaining", "0"))));
        String correlationId = UUID.randomUUID().toString();
        MockServerWebExchange ex = exchange(MockServerHttpRequest.get("/api/v1/orders").header("X-Correlation-Id", correlationId));

        filter.filter(ex, chain).block();

        assertThat(passed).isFalse();
        assertThat(ex.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(ex.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(ex.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("1");
        assertThat(ex.getResponse().getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("0");
        Map<?, ?> body = new ObjectMapper().readValue(
                ex.getResponse().getBodyAsString().block().getBytes(StandardCharsets.UTF_8), Map.class);
        assertThat(body.get("status")).isEqualTo(429);
        assertThat(body.get("code")).isEqualTo("RATE_LIMITED");
        assertThat(body.get("instance")).isEqualTo("/api/v1/orders");
        assertThat(body.get("correlationId")).isEqualTo(correlationId);
        assertThat(meters.counter(RateLimitGlobalFilter.METRIC, "policy", RateLimitGlobalFilter.USER_POLICY).count())
                .isEqualTo(1.0);
    }

    @Test
    void authenticatedRequestIsKeyedByUserNotByClientHeaders() {
        when(limiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(true, Map.of())));
        MockServerWebExchange ex = exchange(MockServerHttpRequest.get("/api/v1/orders")
                .header("X-Tenant-Id", "00000000-0000-0000-0000-000000000020"));
        ex.getAttributes().put(SessionData.EXCHANGE_ATTRIBUTE,
                new SessionData(USER, "a@b.pl", UUID.randomUUID(), List.of(), List.of(), "jwt"));

        filter.filter(ex, chain).block();

        verify(limiter).isAllowed(RateLimitGlobalFilter.USER_POLICY, "user:" + USER);
    }

    @Test
    void anonymousRequestIsKeyedByPeerAddress() {
        when(limiter.isAllowed(anyString(), anyString())).thenReturn(Mono.just(new RateLimiter.Response(true, Map.of())));
        MockServerWebExchange ex = exchange(MockServerHttpRequest.post("/api/v1/auth/login")
                .remoteAddress(new InetSocketAddress("10.1.2.3", 5555)).header("X-Forwarded-For", "1.1.1.1"));

        filter.filter(ex, chain).block();

        verify(limiter).isAllowed(RateLimitGlobalFilter.USER_POLICY, "ip:10.1.2.3");
    }

    @Test
    void importUploadsUseTheImportBucketAndItsRetryAfter() {
        when(limiter.isAllowed(eq(RateLimitGlobalFilter.IMPORT_POLICY), anyString()))
                .thenReturn(Mono.just(new RateLimiter.Response(false, Map.of())));
        MockServerWebExchange ex = exchange(MockServerHttpRequest.post("/api/v1/imports"));

        filter.filter(ex, chain).block();

        assertThat(ex.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(ex.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("12");
    }

    @Test
    void readingImportJobsIsNotAnImport() {
        assertThat(filter.isImport(exchange(MockServerHttpRequest.get("/api/v1/imports/j-1")))).isFalse();
        assertThat(filter.isImport(exchange(MockServerHttpRequest.post("/api/v1/orders/imports")))).isTrue();
        assertThat(filter.isImport(exchange(MockServerHttpRequest.post("/api/v1/orders")))).isFalse();
    }

    @Test
    void nonApiPathsPreflightAndDisabledLimiterAreNotLimited() {
        filter.filter(exchange(MockServerHttpRequest.get("/ws/connect")), chain).block();
        filter.filter(exchange(MockServerHttpRequest.method(HttpMethod.OPTIONS, "/api/v1/orders")), chain).block();
        RateLimitProperties off = new RateLimitProperties(false, props.user(), props.imports(), props.importPaths(), props.apiKey());
        new RateLimitGlobalFilter(limiter, new RateLimitKeyResolver(), off, null)
                .filter(exchange(MockServerHttpRequest.get("/api/v1/orders")), chain).block();

        verify(limiter, never()).isAllowed(anyString(), anyString());
        assertThat(passed).isTrue();
    }

    @Test
    void policyValidatesAndComputesRetryAfter() {
        assertThat(new RateLimitProperties.Policy(20, 40, 1).retryAfterSeconds()).isEqualTo(1);
        assertThat(new RateLimitProperties.Policy(1, 60, 12).retryAfterSeconds()).isEqualTo(12);
        assertThat(new RateLimitProperties.Policy(5, 60, 12).retryAfterSeconds()).isEqualTo(3);
        assertThatThrownBy(() -> new RateLimitProperties.Policy(0, 40, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitProperties.Policy(1, 5, 12)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void configMapsPolicyToRedisRateLimiterConfig() {
        var c = RateLimitConfiguration.config(new RateLimitProperties.Policy(1, 60, 12));
        assertThat(c.getReplenishRate()).isEqualTo(1);
        assertThat(c.getBurstCapacity()).isEqualTo(60);
        assertThat(c.getRequestedTokens()).isEqualTo(12);
    }

    private static MockServerWebExchange exchange(MockServerHttpRequest.BaseBuilder<?> request) {
        return MockServerWebExchange.from(request.build());
    }
}
