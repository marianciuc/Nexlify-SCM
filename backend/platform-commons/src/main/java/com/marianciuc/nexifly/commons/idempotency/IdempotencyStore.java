package com.marianciuc.nexifly.commons.idempotency;

import java.time.Duration;
import java.util.Optional;

/**
 * Storage behind {@code IdempotencyKeyFilter}. Implementations must make {@link #reserve} atomic across service
 * instances. Provided: {@link RedisIdempotencyStore} (when a {@code StringRedisTemplate} exists),
 * {@link JdbcIdempotencyStore} (when a {@code DataSource} exists) and {@link InMemoryIdempotencyStore}
 * (single instance / tests, never auto-configured).
 */
public interface IdempotencyStore {

    /**
     * Atomically reserves the scope for a new execution.
     *
     * @param lockTimeout how long the in-flight reservation lives if the request never completes (crash)
     * @return empty if the caller now owns the scope and must execute the request; otherwise the existing record
     */
    Optional<IdempotencyRecord> reserve(IdempotencyScope scope, String requestHash, Duration lockTimeout);

    /** Replaces the reservation by the final response, kept for {@code ttl}. */
    void complete(IdempotencyScope scope, String requestHash, StoredResponse response, Duration ttl);

    /** Drops the reservation (5xx, exception): the client may retry with the same key. */
    void release(IdempotencyScope scope);
}
