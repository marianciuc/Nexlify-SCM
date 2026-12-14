package com.marianciuc.nexifly.logistic.routing;

import java.time.Duration;
import java.time.Instant;

import com.marianciuc.nexifly.logistic.MutableClock;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** L1 matrix cache (vault 21 §3.4): key incl. osm_version, LRU size bound, TTL. */
class MatrixCellCacheTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-26T08:00:00Z"));

    private static MatrixCellCache.Key key(String from, String version) {
        return new MatrixCellCache.Key("car", from, "u3buqx4g", version);
    }

    @Test
    void newGraphVersionNeverHitsOldEntries() {
        MatrixCellCache cache = new MatrixCellCache(10, Duration.ofHours(1), clock);
        cache.put(key("u3bu8c2w", "2026-11-25"), new MatrixCellCache.Cell(34_500, 1740));

        assertThat(cache.get(key("u3bu8c2w", "2026-11-25"))).hasValueSatisfying(c -> assertThat(c.distanceM()).isEqualTo(34_500));
        assertThat(cache.get(key("u3bu8c2w", "2026-12-02"))).isEmpty();
        assertThat(cache.hits()).isEqualTo(1);
        assertThat(cache.misses()).isEqualTo(1);
    }

    @Test
    void evictsLeastRecentlyUsedAboveMaxEntries() {
        MatrixCellCache cache = new MatrixCellCache(2, Duration.ofHours(1), clock);
        cache.put(key("a", "v"), new MatrixCellCache.Cell(1, 1));
        cache.put(key("b", "v"), new MatrixCellCache.Cell(2, 2));
        cache.get(key("a", "v"));                       // a is now most recent
        cache.put(key("c", "v"), new MatrixCellCache.Cell(3, 3));

        assertThat(cache.size()).isEqualTo(2);
        assertThat(cache.get(key("b", "v"))).isEmpty();
        assertThat(cache.get(key("a", "v"))).isPresent();
        assertThat(cache.get(key("c", "v"))).isPresent();
    }

    @Test
    void entriesExpireAfterTtl() {
        MatrixCellCache cache = new MatrixCellCache(10, Duration.ofHours(24), clock);
        cache.put(key("a", "v"), new MatrixCellCache.Cell(1, 1));

        clock.advance(Duration.ofHours(23));
        assertThat(cache.get(key("a", "v"))).isPresent();
        clock.advance(Duration.ofHours(1));
        assertThat(cache.get(key("a", "v"))).isEmpty();
        assertThat(cache.size()).isZero();
    }
}
