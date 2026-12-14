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
 * @param excludedPaths request paths (exact, or a prefix followed by {@code /}) the filter leaves alone because the
 *                     endpoint is idempotent by design and must see every retry, e.g. one whose failures are
 *                     state-dependent and must not be replayed from a stored 4xx (default none)
 */
@ConfigurationProperties("nexlify.idempotency")
public record IdempotencyProperties(Boolean enabled, Duration ttl, Duration lockTimeout, Integer maxKeyLength,
                                  java.util.List<String> excludedPaths) {

    public IdempotencyProperties {
        enabled = enabled == null || enabled;
        ttl = ttl == null ? Duration.ofHours(24) : ttl;
        lockTimeout = lockTimeout == null ? Duration.ofMinutes(5) : lockTimeout;
        maxKeyLength = maxKeyLength == null ? 255 : maxKeyLength;
        excludedPaths = excludedPaths == null ? java.util.List.of() : java.util.List.copyOf(excludedPaths);
    }

    boolean excludes(String path) {
        return path != null && excludedPaths.stream().anyMatch(p -> path.equals(p) || path.startsWith(p + "/"));
    }
}
