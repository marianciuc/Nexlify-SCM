package com.marianciuc.nexifly.logistic.routing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * L1 of the matrix cache (vault 21 §3.4): bounded LRU of matrix cells in memory, in front of the persistent
 * {@code distance_cache}. Key = (profile, geohash-8 from, geohash-8 to, osm_version), so a new graph version never
 * hits old entries; entries also expire after {@code ttl} so that a long-running pod re-reads L2 eventually.
 */
public final class MatrixCellCache {

    public record Key(String profile, String fromCell, String toCell, String osmVersion) {
    }

    public record Cell(double distanceM, double durationS) {
    }

    private record Entry(Cell cell, Instant expiresAt) {
    }

    private final int maxEntries;
    private final Duration ttl;
    private final Clock clock;
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();
    private final LinkedHashMap<Key, Entry> entries;

    public MatrixCellCache(int maxEntries, Duration ttl, Clock clock) {
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("maxEntries must be > 0");
        }
        this.maxEntries = maxEntries;
        this.ttl = ttl;
        this.clock = clock;
        this.entries = new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Key, Entry> eldest) {
                return size() > MatrixCellCache.this.maxEntries;
            }
        };
    }

    public synchronized Optional<Cell> get(Key key) {
        Entry e = entries.get(key);
        if (e == null) {
            misses.incrementAndGet();
            return Optional.empty();
        }
        if (!clock.instant().isBefore(e.expiresAt())) {
            entries.remove(key);
            misses.incrementAndGet();
            return Optional.empty();
        }
        hits.incrementAndGet();
        return Optional.of(e.cell());
    }

    public synchronized void put(Key key, Cell cell) {
        entries.put(key, new Entry(cell, clock.instant().plus(ttl)));
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized void clear() {
        entries.clear();
    }

    public long hits() {
        return hits.get();
    }

    public long misses() {
        return misses.get();
    }
}
