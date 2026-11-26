package com.marianciuc.nexifly.logistic.routing;

import java.util.List;

import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Matrix facade: GraphHopper when {@code logistics.graphhopper.enabled=true}, otherwise (or when GraphHopper fails)
 * the haversine × 1.3 fallback — the result carries {@code matrixSource} (GRAPHHOPPER | FALLBACK).
 */
@Service
public class RoutingService {

    private static final Logger log = LoggerFactory.getLogger(RoutingService.class);

    private final DistanceMatrixProvider graphHopper;
    private final DistanceMatrixProvider fallback;

    @Autowired
    public RoutingService(LogisticsProperties props, JdbcTemplate jdbc,
                          @Value("${logistics.routing.fallback-van-kmh:60}") double fallbackVanKmh,
                          @Value("${logistics.routing.fallback-truck-kmh:50}") double fallbackTruckKmh) {
        this.graphHopper = props.graphhopper().enabled()
                ? new GraphHopperMatrixProvider(props.graphhopper(), jdbc) : null;
        this.fallback = new HaversineMatrixProvider(fallbackVanKmh, fallbackTruckKmh);
    }

    /** For tests: explicit providers. */
    RoutingService(DistanceMatrixProvider graphHopper) {
        this.graphHopper = graphHopper;
        this.fallback = new HaversineMatrixProvider();
    }

    public static RoutingService fallbackOnly() {
        return new RoutingService((DistanceMatrixProvider) null);
    }

    public DistanceMatrix matrix(String profile, List<GeoPoint> points) {
        if (graphHopper != null) {
            try {
                return graphHopper.matrix(profile, points);
            } catch (RuntimeException e) {
                log.warn("GraphHopper unavailable ({}), using haversine fallback", e.getMessage());
            }
        }
        return fallback.matrix(profile, points);
    }

    /** Single leg (km, minutes). */
    public double[] leg(String profile, GeoPoint from, GeoPoint to) {
        DistanceMatrix m = matrix(profile, List.of(from, to));
        return new double[]{m.km(0, 1), m.minutes(0, 1)};
    }
}
