package com.marianciuc.nexifly.logistic.routing;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.HttpClientErrorException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;

/** Matrix facade (vault 21 §3.4 p.5): GraphHopper first, haversine fallback, circuit breaker on failures. */
class RoutingServiceTest {

    private static final GeoPoint SZC = new GeoPoint(53.4129, 14.5869);
    private static final GeoPoint STARGARD = new GeoPoint(53.3367, 15.0499);
    private static final List<GeoPoint> POINTS = List.of(SZC, STARGARD);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-26T08:00:00Z"));
    private final AtomicInteger calls = new AtomicInteger();

    private static DistanceMatrix graphHopperMatrix() {
        return new DistanceMatrix(new double[][]{{0, 40_000}, {41_000, 0}}, new double[][]{{0, 2400}, {2500, 0}},
                MatrixSource.GRAPHHOPPER);
    }

    @Test
    @DisplayName("GraphHopper disabled: fallback only, with the configured fallback speeds")
    void disabledUsesConfiguredFallbackSpeeds() {
        LogisticsProperties props = new LogisticsProperties(null, null, null, null, null, null);
        RoutingService routing = new RoutingService(props, mock(JdbcTemplate.class), clock, 90, 45);

        double[] car = routing.leg("car", SZC, STARGARD);
        double[] truck = routing.leg("truck", SZC, STARGARD);

        double km = GeoPoint.haversineMeters(SZC, STARGARD) * HaversineMatrixProvider.DETOUR_FACTOR / 1000;
        assertThat(car[0]).isCloseTo(km, within(1e-9));
        assertThat(car[1]).isCloseTo(km / 90 * 60, within(1e-9));
        assertThat(truck[1]).isCloseTo(km / 45 * 60, within(1e-9));
        assertThat(routing.matrix("car", POINTS).source()).isEqualTo(MatrixSource.FALLBACK);
        assertThat(RoutingService.fallbackOnly().matrix("van", POINTS).source()).isEqualTo(MatrixSource.FALLBACK);
    }

    @Test
    @DisplayName("GraphHopper enabled in the configuration: the client is wired (unreachable → fallback)")
    void enabledWiresTheGraphHopperClient() {
        LogisticsProperties props = new LogisticsProperties(null, null, null, new LogisticsProperties.GraphHopper(true,
                "http://127.0.0.1:9", 200, 1, 0, null, null, null), null, null);
        RoutingService routing = new RoutingService(props, null, clock, 60, 50);

        assertThat(routing.matrix("car", POINTS).source()).isEqualTo(MatrixSource.FALLBACK);
    }

    @Test
    @DisplayName("healthy GraphHopper: its matrix is used for every call")
    void graphHopperFirst() {
        RoutingService routing = new RoutingService((profile, points) -> {
            calls.incrementAndGet();
            return graphHopperMatrix();
        }, new HaversineMatrixProvider(), clock, Duration.ofSeconds(30));

        double[] leg = routing.leg("truck", SZC, STARGARD);

        assertThat(leg).containsExactly(40.0, 40.0);
        assertThat(routing.matrix("truck", POINTS).source()).isEqualTo(MatrixSource.GRAPHHOPPER);
        assertThat(calls).hasValue(2);
    }

    @Test
    @DisplayName("a failure opens the circuit for circuitOpen: no GraphHopper calls meanwhile, then retried")
    void circuitBreaker() {
        RoutingService routing = new RoutingService((profile, points) -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("timeout");
            }
            return graphHopperMatrix();
        }, new HaversineMatrixProvider(), clock, Duration.ofSeconds(30));

        assertThat(routing.matrix("car", POINTS).source()).isEqualTo(MatrixSource.FALLBACK);
        clock.advance(Duration.ofSeconds(29));
        assertThat(routing.matrix("car", POINTS).source()).isEqualTo(MatrixSource.FALLBACK);
        assertThat(calls).hasValue(1);

        clock.advance(Duration.ofSeconds(1));
        assertThat(routing.matrix("car", POINTS).source()).isEqualTo(MatrixSource.GRAPHHOPPER);
        assertThat(calls).hasValue(2);
    }

    @Test
    @DisplayName("4xx (points outside the extract) falls back for that matrix only: the circuit stays closed")
    void clientErrorKeepsTheCircuitClosed() {
        RoutingService routing = new RoutingService((profile, points) -> {
            if (calls.incrementAndGet() == 1) {
                throw HttpClientErrorException.create(HttpStatus.BAD_REQUEST, "Cannot find point", null, null, null);
            }
            return graphHopperMatrix();
        }, new HaversineMatrixProvider(), clock, Duration.ofSeconds(30));

        assertThat(routing.matrix("car", POINTS).source()).isEqualTo(MatrixSource.FALLBACK);
        assertThat(routing.matrix("car", POINTS).source()).isEqualTo(MatrixSource.GRAPHHOPPER);
        assertThat(calls).hasValue(2);
    }

    @Test
    @DisplayName("matrix helpers: size, km, minutes; points deduplicate on 5 decimals (~1 m)")
    void matrixHelpers() {
        DistanceMatrix m = graphHopperMatrix();
        assertThat(m.size()).isEqualTo(2);
        assertThat(m.km(1, 0)).isEqualTo(41.0);
        assertThat(m.minutes(1, 0)).isCloseTo(41.666, within(0.001));
        assertThat(new GeoPoint(53.412_904, 14.586_896).rounded()).isEqualTo(new GeoPoint(53.4129, 14.5869));
        assertThat(GeoPoint.haversineMeters(SZC, SZC)).isZero();
        assertThat(HaversineMatrixProvider.speedMps("van")).isCloseTo(60 / 3.6, within(1e-9));
        assertThat(HaversineMatrixProvider.speedMps(null)).isCloseTo(50 / 3.6, within(1e-9));
    }
}
