package com.marianciuc.nexifly.logistic.routing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Own GraphHopper instance (vault 21 §3.3–3.4, WP-09). Open-source GraphHopper has no Matrix API, so every matrix
 * cell is one {@code POST /route} ({@code calc_points=false}) unless cached. Two cache levels share the key
 * (profile, geohash-8 from, geohash-8 to, osm_version):
 * <ol>
 *   <li>L1 {@link MatrixCellCache} in memory: LRU ≤ {@code cacheMaxEntries}, TTL {@code cacheTtl};</li>
 *   <li>L2 table {@code distance_cache} (one row per profile/cell pair, overwritten when the graph version changes).</li>
 * </ol>
 * The graph version comes from {@code GET /info} ({@code import_date}, else {@code data_date}, else
 * {@code build_date}) and is re-read every {@code infoRefresh}; a new version makes all older entries miss (IT-GH-03).
 * Misses are resolved by a pool of {@code threads} with a {@code timeoutMs} timeout and one retry. Any failure propagates so that
 * {@link RoutingService} falls back to {@link HaversineMatrixProvider} (IT-GH-02).
 */
public class GraphHopperMatrixProvider implements DistanceMatrixProvider {

    private static final Logger log = LoggerFactory.getLogger(GraphHopperMatrixProvider.class);
    static final int CELL_PRECISION = 8;

    /** Display polylines only. Kept small: a leg is a list of points, not a pair of doubles. */
    private static final int GEOMETRY_CACHE_CAP = 4_000;
    private static final Duration GEOMETRY_NEGATIVE_TTL = Duration.ofSeconds(30);
    private static final Duration GEOMETRY_PAUSE = Duration.ofSeconds(30);
    private static final int GEOMETRY_FAILURES_BEFORE_PAUSE = 3;

    private final RestClient client;
    private final JdbcTemplate jdbc;
    private final ExecutorService pool;
    private final MatrixCellCache l1;
    private final GeometryCache geometries;
    private final Duration cacheTtl;
    private final Duration infoRefresh;
    private final Clock clock;
    private final AtomicLong routeRequests = new AtomicLong();
    private final AtomicLong geometryRequests = new AtomicLong();
    private final AtomicInteger geometryFailures = new AtomicInteger();
    private volatile String osmVersion;
    private volatile Instant osmVersionCheckedAt = Instant.EPOCH;
    private volatile Instant geometryPausedUntil = Instant.EPOCH;

    /**
     * @param jdbc {@code null} disables the persistent level (contract tests without a database)
     */
    public GraphHopperMatrixProvider(LogisticsProperties.GraphHopper props, JdbcTemplate jdbc, Clock clock) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(props.timeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(props.timeoutMs()));
        this.client = RestClient.builder().baseUrl(props.baseUrl()).requestFactory(factory).build();
        this.jdbc = jdbc;
        this.pool = Executors.newFixedThreadPool(props.threads(), r -> {
            Thread t = new Thread(r, "graphhopper-matrix");
            t.setDaemon(true);
            return t;
        });
        this.l1 = new MatrixCellCache(props.cacheMaxEntries(), props.cacheTtl(), clock);
        this.geometries = new GeometryCache(Math.min(props.cacheMaxEntries(), GEOMETRY_CACHE_CAP), clock);
        this.cacheTtl = props.cacheTtl();
        this.infoRefresh = props.infoRefresh();
        this.clock = clock;
    }

    @Override
    public DistanceMatrix matrix(String profile, List<GeoPoint> points) {
        String version = osmVersion();
        int n = points.size();
        double[][] dist = new double[n][n];
        double[][] time = new double[n][n];
        String[] cells = new String[n];
        for (int i = 0; i < n; i++) {
            cells[i] = Geohash.encode(points.get(i).lat(), points.get(i).lng(), CELL_PRECISION);
        }

        // L1
        List<int[]> missing = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (i == j) {
                    continue;
                }
                var hit = l1.get(new MatrixCellCache.Key(profile, cells[i], cells[j], version));
                if (hit.isPresent()) {
                    dist[i][j] = hit.get().distanceM();
                    time[i][j] = hit.get().durationS();
                } else {
                    missing.add(new int[]{i, j});
                }
            }
        }

        // L2
        if (!missing.isEmpty() && jdbc != null) {
            Map<String, MatrixCellCache.Cell> stored = loadStored(profile, version, missing, cells);
            List<int[]> stillMissing = new ArrayList<>();
            for (int[] p : missing) {
                MatrixCellCache.Cell c = stored.get(cells[p[0]] + '>' + cells[p[1]]);
                if (c == null) {
                    stillMissing.add(p);
                    continue;
                }
                dist[p[0]][p[1]] = c.distanceM();
                time[p[0]][p[1]] = c.durationS();
                l1.put(new MatrixCellCache.Key(profile, cells[p[0]], cells[p[1]], version), c);
            }
            missing = stillMissing;
        }

        // GraphHopper, in parallel; all-or-nothing (a partial matrix would mix sources)
        if (!missing.isEmpty()) {
            List<CompletableFuture<double[]>> calls = new ArrayList<>();
            for (int[] p : missing) {
                calls.add(CompletableFuture.supplyAsync(() -> routeWithRetry(profile, points.get(p[0]), points.get(p[1])), pool));
            }
            try {
                CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new)).join();
            } catch (CompletionException e) {
                throw e.getCause() instanceof RuntimeException re ? re : e;
            }
            List<Object[]> rows = new ArrayList<>();
            for (int k = 0; k < missing.size(); k++) {
                int[] p = missing.get(k);
                double[] leg = calls.get(k).join();
                dist[p[0]][p[1]] = leg[0];
                time[p[0]][p[1]] = leg[1];
                l1.put(new MatrixCellCache.Key(profile, cells[p[0]], cells[p[1]], version),
                        new MatrixCellCache.Cell(leg[0], leg[1]));
                rows.add(new Object[]{profile, cells[p[0]], cells[p[1]], leg[0], leg[1], version});
            }
            store(rows);
        }
        return new DistanceMatrix(dist, time, MatrixSource.GRAPHHOPPER);
    }

    /**
     * Road polyline of one leg, for the map. Same profile and {@code [lon, lat]} order as {@link #matrix}, with
     * {@code calc_points=true}. A request-level custom model is not sent: it disables contraction hierarchies, so the
     * line would no longer be the path whose length the matrix stored. The profile name ({@code car} / {@code truck})
     * is what selects the server-side custom model (mass, height, width, length, speed).
     *
     * <p>Does not read or write {@code distance_cache} and does not count as a matrix failure. Empty when GraphHopper
     * is down, the leg is outside the extract, or a short run of failures has paused geometry for
     * {@link #GEOMETRY_PAUSE}.
     */
    public Optional<List<GeoPoint>> geometry(String profile, GeoPoint a, GeoPoint b) {
        GeometryCache.Key key = null;
        try {
            String version = osmVersion();
            key = new GeometryCache.Key(profile,
                    Geohash.encode(a.lat(), a.lng(), CELL_PRECISION),
                    Geohash.encode(b.lat(), b.lng(), CELL_PRECISION),
                    version);
            Optional<List<GeoPoint>> hit = geometries.get(key);
            if (hit.isPresent()) {
                return hit.get().size() >= 2 ? Optional.of(hit.get()) : Optional.empty();
            }
            if (!clock.instant().isBefore(geometryPausedUntil)) {
                List<GeoPoint> points = fetchGeometryRetry(profile, a, b);
                geometries.put(key, points, cacheTtl);
                geometryFailures.set(0);
                return Optional.of(points);
            }
            return Optional.empty();
        } catch (RuntimeException e) {
            if (key != null) {
                geometries.put(key, List.of(), GEOMETRY_NEGATIVE_TTL);
            }
            int failures = geometryFailures.incrementAndGet();
            if (failures >= GEOMETRY_FAILURES_BEFORE_PAUSE) {
                geometryPausedUntil = clock.instant().plus(GEOMETRY_PAUSE);
                geometryFailures.set(0);
            }
            log.debug("GraphHopper geometry unavailable: {}", e.toString());
            return Optional.empty();
        }
    }

    private List<GeoPoint> fetchGeometryRetry(String profile, GeoPoint a, GeoPoint b) {
        try {
            return fetchGeometry(profile, a, b);
        } catch (RuntimeException first) {
            log.debug("GraphHopper geometry retry after {}", first.toString());
            return fetchGeometry(profile, a, b);
        }
    }

    private List<GeoPoint> fetchGeometry(String profile, GeoPoint a, GeoPoint b) {
        geometryRequests.incrementAndGet();
        JsonNode body = client.post().uri("/route")
                .body(Map.of(
                        "points", List.of(List.of(a.lng(), a.lat()), List.of(b.lng(), b.lat())),
                        "profile", profile,
                        "calc_points", true,
                        "instructions", false,
                        "points_encoded", true))
                .retrieve()
                .body(JsonNode.class);
        JsonNode path = body == null ? null : body.path("paths").path(0);
        JsonNode points = path == null ? null : path.get("points");
        if (points == null || points.isMissingNode() || points.isNull()) {
            throw new IllegalStateException("GraphHopper returned no geometry");
        }
        List<GeoPoint> decoded = points.isTextual()
                ? PolylineCodec.decode(points.asString())
                : decodeCoordinates(points);
        if (decoded.size() < 2) {
            throw new IllegalStateException("GraphHopper geometry has fewer than 2 points");
        }
        return decoded;
    }

    /** GeoJSON LineString ({@code coordinates} are {@code [lon, lat]}) or a bare array of the same. */
    private static List<GeoPoint> decodeCoordinates(JsonNode points) {
        JsonNode coordinates = points.has("coordinates") ? points.get("coordinates") : points;
        if (!coordinates.isArray()) {
            throw new IllegalStateException("GraphHopper geometry is not a line");
        }
        List<GeoPoint> path = new ArrayList<>();
        for (JsonNode pair : coordinates) {
            path.add(new GeoPoint(pair.path(1).asDouble(), pair.path(0).asDouble()));
        }
        return path;
    }

    private Map<String, MatrixCellCache.Cell> loadStored(String profile, String version, List<int[]> missing,
                                                         String[] cells) {
        Set<String> from = new LinkedHashSet<>();
        Set<String> to = new LinkedHashSet<>();
        for (int[] p : missing) {
            from.add(cells[p[0]]);
            to.add(cells[p[1]]);
        }
        String sql = "SELECT from_cell, to_cell, distance_m, duration_s FROM distance_cache"
                + " WHERE profile = ? AND osm_version = ? AND from_cell IN (" + placeholders(from.size())
                + ") AND to_cell IN (" + placeholders(to.size()) + ")";
        List<Object> args = new ArrayList<>();
        args.add(profile);
        args.add(version);
        args.addAll(from);
        args.addAll(to);
        Map<String, MatrixCellCache.Cell> result = new HashMap<>();
        try {
            jdbc.query(sql, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                result.put(rs.getString(1) + '>' + rs.getString(2),
                        new MatrixCellCache.Cell(rs.getDouble(3), rs.getDouble(4)));
            }, args.toArray());
        } catch (RuntimeException e) {
            log.warn("distance_cache read failed ({}), asking GraphHopper", e.getMessage());
        }
        return result;
    }

    private void store(List<Object[]> rows) {
        if (jdbc == null || rows.isEmpty()) {
            return;
        }
        try {
            jdbc.batchUpdate("""
                    INSERT INTO distance_cache (profile, from_cell, to_cell, distance_m, duration_s, osm_version)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (profile, from_cell, to_cell) DO UPDATE
                      SET distance_m = EXCLUDED.distance_m, duration_s = EXCLUDED.duration_s,
                          osm_version = EXCLUDED.osm_version, created_at = now()
                    """, rows);
        } catch (RuntimeException e) {
            log.warn("distance_cache write failed: {}", e.getMessage());
        }
    }

    private static String placeholders(int n) {
        return String.join(",", Collections.nCopies(n, "?"));
    }

    private double[] routeWithRetry(String profile, GeoPoint a, GeoPoint b) {
        try {
            return route(profile, a, b);
        } catch (RuntimeException first) {
            log.debug("GraphHopper retry after {}", first.getMessage());
            return route(profile, a, b);
        }
    }

    private double[] route(String profile, GeoPoint a, GeoPoint b) {
        routeRequests.incrementAndGet();
        JsonNode body = client.post().uri("/route")
                .body(Map.of(
                        "points", List.of(List.of(a.lng(), a.lat()), List.of(b.lng(), b.lat())),
                        "profile", profile,
                        "calc_points", false,
                        "instructions", false))
                .retrieve()
                .body(JsonNode.class);
        JsonNode path = body == null ? null : body.path("paths").path(0);
        if (path == null || path.isMissingNode()) {
            throw new IllegalStateException("GraphHopper returned no path");
        }
        return new double[]{path.path("distance").asDouble(), path.path("time").asDouble() / 1000.0};
    }

    /** Graph version for the cache key; re-read every {@code infoRefresh} (a new import changes it). */
    String osmVersion() {
        Instant now = clock.instant();
        if (osmVersion == null || !now.isBefore(osmVersionCheckedAt.plus(infoRefresh))) {
            JsonNode info = client.get().uri("/info").retrieve().body(JsonNode.class);
            String v = graphVersion(info);
            if (osmVersion != null && !osmVersion.equals(v)) {
                log.info("GraphHopper graph version changed {} -> {}: matrix cache invalidated", osmVersion, v);
                l1.clear();
                geometries.clear();
                geometryPausedUntil = Instant.EPOCH;
                geometryFailures.set(0);
            }
            osmVersion = v;
            osmVersionCheckedAt = now;
        }
        return osmVersion;
    }

    /**
     * {@code import_date} comes first: profile rules are baked into the graph, so every re-import has to invalidate the
     * cache, even with the same OSM data. {@code data_date} is the Unix epoch when the PBF header has no timestamp
     * ({@code osmium merge} drops it), which says nothing about the graph.
     */
    private static String graphVersion(JsonNode info) {
        if (info != null) {
            for (String field : List.of("import_date", "data_date", "build_date")) {
                String v = info.path(field).asString(null);
                if (v != null && !v.isBlank() && !v.startsWith("1970-01-01")) {
                    return v;
                }
            }
        }
        return "unknown";
    }

    /** Number of {@code POST /route} calls made (cache misses incl. retries). */
    public long routeRequests() {
        return routeRequests.get();
    }

    /** Number of geometry {@code POST /route} calls (cache misses). Matrix calls are not included. */
    public long geometryRequests() {
        return geometryRequests.get();
    }

    public MatrixCellCache l1() {
        return l1;
    }
}
