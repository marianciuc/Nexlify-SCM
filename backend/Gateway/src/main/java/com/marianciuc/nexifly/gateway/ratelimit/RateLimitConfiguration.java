package com.marianciuc.nexifly.gateway.ratelimit;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Wires the edge rate limit: Spring Cloud Gateway's {@link RedisRateLimiter} (auto-configured with the reactive Redis
 * template and its Lua token-bucket script) gets one config per policy, and {@link RateLimitGlobalFilter} applies it
 * to every API route.
 */
@Configuration
@EnableConfigurationProperties(RateLimitProperties.class)
public class RateLimitConfiguration {

    /** Also the key for any route that adds the built-in {@code RequestRateLimiter} filter. */
    @Bean
    @Primary
    public KeyResolver rateLimitKeyResolver() {
        return new RateLimitKeyResolver();
    }

    @Bean
    public RateLimitGlobalFilter rateLimitGlobalFilter(RedisRateLimiter redisRateLimiter, KeyResolver rateLimitKeyResolver,
                                                       RateLimitProperties properties,
                                                       ObjectProvider<MeterRegistry> meters) {
        redisRateLimiter.getConfig().put(RateLimitGlobalFilter.USER_POLICY, config(properties.user()));
        redisRateLimiter.getConfig().put(RateLimitGlobalFilter.API_KEY_POLICY, config(properties.apiKey()));
        redisRateLimiter.getConfig().put(RateLimitGlobalFilter.IMPORT_POLICY, config(properties.imports()));
        return new RateLimitGlobalFilter(redisRateLimiter, rateLimitKeyResolver, properties, meters.getIfAvailable());
    }

    static RedisRateLimiter.Config config(RateLimitProperties.Policy p) {
        return new RedisRateLimiter.Config()
                .setReplenishRate(p.replenishRate())
                .setBurstCapacity(p.burstCapacity())
                .setRequestedTokens(p.requestedTokens());
    }
}
