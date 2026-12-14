package com.marianciuc.nexifly.gateway.ratelimit;

import java.util.List;

import com.marianciuc.nexifly.gateway.apikey.ApiKeyAuthGlobalFilter;
import com.marianciuc.nexifly.gateway.web.GatewayProblems;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.PathContainer;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

/**
 * {@code RequestRateLimiter} of the edge (vault 31 §4): every {@code /api/**} request takes tokens from a Redis bucket
 * ({@link RateLimiter}, i.e. Spring Cloud Gateway's {@code RedisRateLimiter}) keyed by {@link RateLimitKeyResolver}.
 * Over the limit → 429 {@code application/problem+json} {@code code = RATE_LIMITED} with {@code Retry-After}
 * (seconds) and the {@code X-RateLimit-*} headers. Runs after {@code OpaqueTokenGlobalFilter} (it needs the resolved
 * session: unauthenticated calls to protected paths are already 401) and before routing. The built-in
 * {@code RequestRateLimiter} route filter is not used because it answers 429 with an empty body. Redis errors fail
 * open ({@code RedisRateLimiter} allows the request).
 */
@Slf4j
public class RateLimitGlobalFilter implements GlobalFilter, Ordered {

    public static final String USER_POLICY = "nexlify-user";
    public static final String IMPORT_POLICY = "nexlify-import";
    public static final String API_KEY_POLICY = "nexlify-apikey";
    public static final String CODE = "RATE_LIMITED";
    public static final String METRIC = "gateway.ratelimit.rejected";

    private final RateLimiter<?> limiter;
    private final KeyResolver keyResolver;
    private final RateLimitProperties properties;
    private final List<PathPattern> importPaths;
    private final MeterRegistry meters;

    public RateLimitGlobalFilter(RateLimiter<?> limiter, KeyResolver keyResolver, RateLimitProperties properties,
                                 MeterRegistry meters) {
        this.limiter = limiter;
        this.keyResolver = keyResolver;
        this.properties = properties;
        this.meters = meters;
        PathPatternParser parser = new PathPatternParser();
        this.importPaths = properties.importPaths().stream().map(parser::parse).toList();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (!properties.enabled() || !path.startsWith("/api/") || HttpMethod.OPTIONS.equals(exchange.getRequest().getMethod())) {
            return chain.filter(exchange);
        }
        boolean isImport = isImport(exchange);
        boolean apiKey = exchange.getAttributes().containsKey(ApiKeyAuthGlobalFilter.EXCHANGE_ATTRIBUTE);
        String policy = isImport ? IMPORT_POLICY : apiKey ? API_KEY_POLICY : USER_POLICY;
        RateLimitProperties.Policy limits = isImport ? properties.imports()
                : apiKey ? properties.apiKey() : properties.user();
        return keyResolver.resolve(exchange)
                .defaultIfEmpty("anonymous")
                .flatMap(key -> limiter.isAllowed(policy, key)
                        .flatMap(response -> {
                            HttpHeaders headers = exchange.getResponse().getHeaders();
                            response.getHeaders().forEach(headers::set);
                            if (response.isAllowed()) {
                                return chain.filter(exchange);
                            }
                            return reject(exchange, policy, key, limits);
                        }));
    }

    boolean isImport(ServerWebExchange exchange) {
        HttpMethod method = exchange.getRequest().getMethod();
        if (!(HttpMethod.POST.equals(method) || HttpMethod.PUT.equals(method) || HttpMethod.PATCH.equals(method))) {
            return false;
        }
        PathContainer path = exchange.getRequest().getPath().pathWithinApplication();
        return importPaths.stream().anyMatch(p -> p.matches(path));
    }

    private Mono<Void> reject(ServerWebExchange exchange, String policy, String key, RateLimitProperties.Policy limits) {
        long retryAfter = limits.retryAfterSeconds();
        log.info("Rate limit {} exceeded by {} on {} {}", policy, key, exchange.getRequest().getMethod(),
                exchange.getRequest().getPath().value());
        if (meters != null) {
            meters.counter(METRIC, "policy", policy).increment();
        }
        exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
        return GatewayProblems.write(exchange, HttpStatus.TOO_MANY_REQUESTS, CODE,
                "Too many requests, retry in " + retryAfter + " s");
    }

    /** After the opaque-token filter (HIGHEST_PRECEDENCE + 5), before routing. */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }
}
