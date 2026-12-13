package com.marianciuc.nexifly.logistic.routing;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import com.marianciuc.nexifly.logistic.routing.RoadGeometryDtos.DriverLegGeometry;
import com.marianciuc.nexifly.logistic.routing.RoadGeometryDtos.LegGeometry;
import com.marianciuc.nexifly.logistic.routing.RoadGeometryDtos.RunGeometry;
import com.marianciuc.nexifly.logistic.routing.TripRoads.LoadedTrip;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TripRoadsTest {

    private static final GeoPoint DEPOT = new GeoPoint(53.4129, 14.5869);
    private static final GeoPoint FIRST = new GeoPoint(53.5523, 14.5718);
    private static final GeoPoint SECOND = new GeoPoint(53.3367, 15.0499);

    @Test
    void drawsDepotLegsAndFallsBackPerLeg() {
        List<GeoPoint> bend = List.of(DEPOT, new GeoPoint(53.48, 14.60), FIRST);
        RoadGeometry roads = (profile, from, to) -> {
            assertThat(profile).isEqualTo("truck");
            if (from.equals(DEPOT) && to.equals(FIRST)) {
                return Optional.of(bend);
            }
            if (from.equals(FIRST) && to.equals(SECOND)) {
                return Optional.empty();
            }
            throw new IllegalStateException("down");
        };

        RunGeometry geometry = TripRoads.trace(
                List.of(new LoadedTrip("TR-2105", "truck", DEPOT, List.of(FIRST, SECOND))),
                roads, Runnable::run);

        assertThat(geometry.trips()).hasSize(1);
        List<LegGeometry> legs = geometry.trips().get(0).legs();
        assertThat(legs).extracting(LegGeometry::kind)
                .containsExactly(TripRoads.OUTBOUND, TripRoads.BETWEEN, TripRoads.RETURN);
        assertThat(legs.get(0).road()).isTrue();
        assertThat(legs.get(0).points()).isEqualTo(bend);
        assertThat(legs.get(1).road()).isFalse();
        assertThat(legs.get(1).points()).containsExactly(FIRST, SECOND);
        assertThat(legs.get(2).road()).isFalse();
        assertThat(legs.get(2).points()).containsExactly(SECOND, DEPOT);
    }

    @Test
    void withoutADepotOnlyConnectsStops() {
        RoadGeometry roads = (profile, from, to) -> Optional.of(List.of(from, new GeoPoint(1, 1), to));

        RunGeometry geometry = TripRoads.trace(
                List.of(new LoadedTrip("TR-1", "car", null, List.of(FIRST, SECOND))),
                roads, Runnable::run);

        assertThat(geometry.trips().get(0).legs()).extracting(LegGeometry::kind)
                .containsExactly(TripRoads.BETWEEN);
    }

    @Test
    void identicalEndpointsDoNotCallGraphHopper() {
        AtomicInteger calls = new AtomicInteger();
        RoadGeometry roads = (profile, from, to) -> {
            calls.incrementAndGet();
            return Optional.empty();
        };

        DriverLegGeometry leg = TripRoads.driverLeg("car", FIRST, FIRST, roads);

        assertThat(calls).hasValue(0);
        assertThat(leg.road()).isTrue();
        assertThat(leg.points()).containsExactly(FIRST, FIRST);
    }
}
