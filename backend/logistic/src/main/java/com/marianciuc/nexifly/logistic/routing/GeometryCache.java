package com.marianciuc.nexifly.logistic.routing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory LRU of road polylines. Separate from {@link MatrixCellCache}: geometry is display-only and is never
 * written to {@code distance_cache}. An empty list is a negative entry (GraphHopper had no path, or the call failed).
 */
final class GeometryCache {

    record Key(String profile, String fromCell, String toCell, String osmVersion) {
    }

    private record Entry(List<GeoPoint> points, Instant expiresAt) {
    }

    private final int maxEntries;
    private final Clock clock;
    private final LinkedHashMap<Key, Entry> entries;

    GeometryCache(int maxEntries, Clock clock) {
        this.maxEntries = Math.max(1, maxEntries);
        this.clock = clock;
        this.entries = new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Key, Entry> eldest) {
                return size() > GeometryCache.this.maxEntries;
            }
        };
    }

    synchronized Optional<List<GeoPoint>> get(Key key) {
        Entry e = entries.get(key);
        if (e == null) {
            return Optional.empty();
        }
        if (!clock.instant().isBefore(e.expiresAt())) {
            entries.remove(key);
            return Optional.empty();
        }
        return Optional.of(e.points());
    }

    synchronized void put(Key key, List<GeoPoint> points, Duration ttl) {
        entries.put(key, new Entry(List.copyOf(points), clock.instant().plus(ttl)));
    }

    synchronized void clear() {
        entries.clear();
    }
}
