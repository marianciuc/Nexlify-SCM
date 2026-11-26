package com.marianciuc.nexifly.logistic.routing;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Own GraphHopper instance (vault 21 §3.3–3.4, WP-09): one {@code POST /route} per matrix cell that is not in
 * {@code distance_cache} (geohash-8 cells, invalidated by the graph version from {@code GET /info}); misses are
 * resolved by a pool of threads with a 2 s timeout and one retry. Any failure propagates so that
 * {@link RoutingService} falls back to {@link HaversineMatrixProvider}.
 */
public class GraphHopperMatrixProvider implements DistanceMatrixProvider {

    private static final Logger log = LoggerFactory.getLogger(GraphHopperMatrixProvider.class);

    private final RestClient client;
    private final JdbcTemplate jdbc;
    private final ExecutorService pool;
    private volatile String osmVersion;

    public GraphHopperMatrixProvider(LogisticsProperties.GraphHopper props, JdbcTemplate jdbc) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(props.timeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(props.timeoutMs()));
        this.client = RestClient.builder().baseUrl(props.baseUrl()).requestFactory(factory).build();
        this.jdbc = jdbc;
        this.pool = Executors.newFixedThreadPool(props.threads());
    }

    @Override
    public DistanceMatrix matrix(String profile, List<GeoPoint> points) {
        String version = osmVersion();
        int n = points.size();
        double[][] dist = new double[n][n];
        double[][] time = new double[n][n];
        List<CompletableFuture<Void>> misses = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (i == j) {
                    continue;
                }
                final int fi = i;
                final int fj = j;
                String from = Geohash.encode(points.get(i).lat(), points.get(i).lng(), 8);
                String to = Geohash.encode(points.get(j).lat(), points.get(j).lng(), 8);
                List<double[]> cached = jdbc.query("""
                        SELECT distance_m, duration_s FROM distance_cache
                        WHERE profile = ? AND from_cell = ? AND to_cell = ? AND osm_version = ?
                        """, (rs, k) -> new double[]{rs.getDouble(1), rs.getDouble(2)}, profile, from, to, version);
                if (!cached.isEmpty()) {
                    dist[i][j] = cached.get(0)[0];
                    time[i][j] = cached.get(0)[1];
                    continue;
                }
                misses.add(CompletableFuture.runAsync(() -> {
                    double[] leg = routeWithRetry(profile, points.get(fi), points.get(fj));
                    dist[fi][fj] = leg[0];
                    time[fi][fj] = leg[1];
                    jdbc.update("""
                            INSERT INTO distance_cache (profile, from_cell, to_cell, distance_m, duration_s, osm_version)
                            VALUES (?, ?, ?, ?, ?, ?)
                            ON CONFLICT (profile, from_cell, to_cell) DO UPDATE
                              SET distance_m = EXCLUDED.distance_m, duration_s = EXCLUDED.duration_s,
                                  osm_version = EXCLUDED.osm_version, created_at = now()
                            """, profile, from, to, leg[0], leg[1], version);
                }, pool));
            }
        }
        CompletableFuture.allOf(misses.toArray(CompletableFuture[]::new)).join();
        return new DistanceMatrix(dist, time, MatrixSource.GRAPHHOPPER);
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

    private String osmVersion() {
        if (osmVersion == null) {
            JsonNode info = client.get().uri("/info").retrieve().body(JsonNode.class);
            String v = info == null ? null : info.path("data_date").asString(null);
            if (v == null && info != null) {
                v = info.path("build_date").asString("unknown");
            }
            osmVersion = v == null ? "unknown" : v;
        }
        return osmVersion;
    }

    public MatrixSource source() {
        return MatrixSource.GRAPHHOPPER;
    }
}
