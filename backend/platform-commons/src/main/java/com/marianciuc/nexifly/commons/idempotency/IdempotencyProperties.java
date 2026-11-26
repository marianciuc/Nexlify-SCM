package com.marianciuc.nexifly.commons.idempotency;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code nexlify.idempotency.*}.
 *
 * @param enabled      register the {@code Idempotency-Key} filter (default {@code true})
 * @param ttl          how long a completed response is replayed (default 24 h)
 * @param lockTimeout  how long an in-flight reservation survives a crashed request (default 5 min)
 * @param maxKeyLength longer keys are rejected with 400 (default 255)
 */
@ConfigurationProperties("nexlify.idempotency")
public record IdempotencyProperties(Boolean enabled, Duration ttl, Duration lockTimeout, Integer maxKeyLength) {

    public IdempotencyProperties {
        enabled = enabled == null || enabled;
        ttl = ttl == null ? Duration.ofHours(24) : ttl;
        lockTimeout = lockTimeout == null ? Duration.ofMinutes(5) : lockTimeout;
        maxKeyLength = maxKeyLength == null ? 255 : maxKeyLength;
    }
}
