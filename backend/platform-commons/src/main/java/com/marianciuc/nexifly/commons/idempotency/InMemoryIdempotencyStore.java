package com.marianciuc.nexifly.commons.idempotency;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Process-local store for tests and single-instance tools. Not auto-configured. */
public class InMemoryIdempotencyStore implements IdempotencyStore {

    private record Entry(IdempotencyRecord record, Instant expiresAt) {
    }

    private final ConcurrentMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final Clock clock;

    public InMemoryIdempotencyStore() {
        this(Clock.systemUTC());
    }

    public InMemoryIdempotencyStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Optional<IdempotencyRecord> reserve(IdempotencyScope scope, String requestHash, Duration lockTimeout) {
        Instant now = clock.instant();
        Entry fresh = new Entry(new IdempotencyRecord(requestHash, null), now.plus(lockTimeout));
        Entry winner = entries.compute(scope.id(),
                (id, existing) -> existing == null || !existing.expiresAt().isAfter(now) ? fresh : existing);
        return winner == fresh ? Optional.empty() : Optional.of(winner.record());
    }

    @Override
    public void complete(IdempotencyScope scope, String requestHash, StoredResponse response, Duration ttl) {
        entries.put(scope.id(), new Entry(new IdempotencyRecord(requestHash, response), clock.instant().plus(ttl)));
    }

    @Override
    public void release(IdempotencyScope scope) {
        entries.remove(scope.id());
    }
}
