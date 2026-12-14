package com.marianciuc.nexifly.gateway.ratelimit;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Edge rate limits (vault 31 §4, NFR-004 / STRIDE DoS, T-SEC-06): token buckets in Redis
 * ({@code RedisRateLimiter} of Spring Cloud Gateway). Defaults = the spec: 20 req/s per user with a burst of 40;
 * imports (mutating calls on {@link #importPaths()}) 5 req/min. Every value is overridable via env (application.yml);
 * profile {@code local} (dev-up.sh, Playwright E2E, k6) sets generous values.
 *
 * @param enabled     master switch ({@code GATEWAY_RATE_LIMIT_ENABLED})
 * @param user        bucket of every {@code /api/**} call, per user (session) or, unauthenticated, per client IP
 * @param imports     bucket of POST/PUT/PATCH on {@link #importPaths()}, per user, instead of {@link #user()}
 * @param importPaths path patterns ({@code PathPattern} syntax) of the import endpoints
 * @param apiKey      bucket of the calls authenticated by an API key (WS-0b), per connection: default 10 req/s
 *                    sustained with a burst of 600 (= the 600 req/min a new connection is created with)
 */
@ConfigurationProperties("nexlify.gateway.rate-limit")
public record RateLimitProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue({"20", "40", "1"}) Policy user,
        @DefaultValue({"1", "60", "12"}) Policy imports,
        @DefaultValue({"/api/v1/imports", "/api/v1/imports/**", "/api/v1/orders/imports", "/api/v1/orders/imports/**"})
        List<String> importPaths,
        @DefaultValue({"10", "600", "1"}) Policy apiKey) {

    /**
     * One token bucket ({@code RedisRateLimiter.Config} semantics): {@code replenishRate} tokens per second, at most
     * {@code burstCapacity} stored, {@code requestedTokens} per request. 5 req/min = (1, 60, 12): a request costs 12
     * tokens, 60 tokens refill in a minute.
     */
    public record Policy(@DefaultValue("20") int replenishRate, @DefaultValue("40") long burstCapacity,
                         @DefaultValue("1") int requestedTokens) {

        public Policy {
            if (replenishRate < 1 || requestedTokens < 1 || burstCapacity < requestedTokens) {
                throw new IllegalArgumentException("rate limit policy needs replenishRate >= 1, requestedTokens >= 1 "
                        + "and burstCapacity >= requestedTokens: " + replenishRate + "/" + burstCapacity + "/"
                        + requestedTokens);
            }
        }

        /** Seconds until one more request fits into an empty bucket ({@code Retry-After}). */
        public long retryAfterSeconds() {
            return Math.max(1, (requestedTokens + replenishRate - 1) / replenishRate);
        }
    }
}
