package com.marianciuc.nexifly.logistic.routing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

/**
 * Matrix facade: GraphHopper when {@code logistics.graphhopper.enabled=true}, otherwise (or when GraphHopper fails)
 * the haversine × 1.3 fallback — the result carries {@code matrixSource} (GRAPHHOPPER | FALLBACK). A GraphHopper
 * failure opens a simple circuit for {@code circuitOpen} (vault 21 §3.4 p.5): meanwhile every matrix is FALLBACK
 * without waiting for timeouts. A 4xx answer (points outside the imported extract) falls back for that matrix only.
 */
@Service
public class RoutingService implements RoadGeometry {

    private static final Logger log = LoggerFactory.getLogger(RoutingService.class);

    private final DistanceMatrixProvider graphHopper;
    private final DistanceMatrixProvider fallback;
    private final Clock clock;
    private final Duration circuitOpen;
    private volatile Instant openUntil = Instant.EPOCH;

    @Autowired
    public RoutingService(LogisticsProperties props, JdbcTemplate jdbc, Clock clock,
                          @Value("${logistics.routing.fallback-van-kmh:60}") double fallbackVanKmh,
                          @Value("${logistics.routing.fallback-truck-kmh:50}") double fallbackTruckKmh) {
        this(props.graphhopper().enabled() ? new GraphHopperMatrixProvider(props.graphhopper(), jdbc, clock) : null,
                new HaversineMatrixProvider(fallbackVanKmh, fallbackTruckKmh), clock, props.graphhopper().circuitOpen());
        log.info("Routing matrix: {}", graphHopper == null ? "haversine fallback only"
                : "GraphHopper " + props.graphhopper().baseUrl() + " (fallback on failure)");
    }

    public RoutingService(DistanceMatrixProvider graphHopper, DistanceMatrixProvider fallback, Clock clock,
                          Duration circuitOpen) {
        this.graphHopper = graphHopper;
        this.fallback = fallback;
        this.clock = clock;
        this.circuitOpen = circuitOpen;
    }

    /** For tests: explicit GraphHopper provider, spec fallback speeds, circuit disabled. */
    RoutingService(DistanceMatrixProvider graphHopper) {
        this(graphHopper, new HaversineMatrixProvider(), Clock.systemUTC(), Duration.ZERO);
    }

    public static RoutingService fallbackOnly() {
        return new RoutingService((DistanceMatrixProvider) null);
    }

    public DistanceMatrix matrix(String profile, List<GeoPoint> points) {
        if (graphHopper != null && !clock.instant().isBefore(openUntil)) {
            try {
                return graphHopper.matrix(profile, points);
            } catch (HttpClientErrorException e) {
                // 4xx: GraphHopper is up but cannot route these points (e.g. outside the imported extract).
                log.info("GraphHopper cannot route {} points ({}), haversine fallback", points.size(), e.getStatusCode());
            } catch (RuntimeException e) {
                openUntil = clock.instant().plus(circuitOpen);
                log.warn("GraphHopper unavailable ({}), using haversine fallback for {}", e.getMessage(), circuitOpen);
            }
        }
        return fallback.matrix(profile, points);
    }

    /**
     * Display polyline of one leg. Does not go through {@link #matrix}: a geometry failure does not open the circuit
     * and does not change planned kilometres. Empty when GraphHopper is off, the circuit is already open, or the leg
     * has no path.
     */
    @Override
    public Optional<List<GeoPoint>> road(String profile, GeoPoint from, GeoPoint to) {
        if (!(graphHopper instanceof GraphHopperMatrixProvider gh) || clock.instant().isBefore(openUntil)) {
            return Optional.empty();
        }
        return gh.geometry(profile, from, to);
    }

    /** Single leg (km, minutes). */
    public double[] leg(String profile, GeoPoint from, GeoPoint to) {
        DistanceMatrix m = matrix(profile, List.of(from, to));
        return new double[]{m.km(0, 1), m.minutes(0, 1)};
    }
}
