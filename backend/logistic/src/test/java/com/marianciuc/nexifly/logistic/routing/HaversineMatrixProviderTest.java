package com.marianciuc.nexifly.logistic.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;

import org.junit.jupiter.api.Test;

class HaversineMatrixProviderTest {

    private static final List<GeoPoint> SZCZECIN_GDANSK = List.of(new GeoPoint(53.4129, 14.5869), new GeoPoint(54.3712, 18.6731));

    @Test
    void specDefaultsAreSixtyAndFiftyKmh() {
        DistanceMatrix van = new HaversineMatrixProvider().matrix("van", SZCZECIN_GDANSK);
        DistanceMatrix truck = new HaversineMatrixProvider().matrix("truck", SZCZECIN_GDANSK);

        assertThat(van.durationS()[0][1]).isCloseTo(van.distanceM()[0][1] / (60 / 3.6), within(1e-6));
        assertThat(truck.durationS()[0][1]).isCloseTo(truck.distanceM()[0][1] / (50 / 3.6), within(1e-6));
    }

    @Test
    void configuredSpeedsShortenTravelTimeButNotDistance() {
        DistanceMatrix spec = new HaversineMatrixProvider().matrix("van", SZCZECIN_GDANSK);
        DistanceMatrix local = new HaversineMatrixProvider(80, 70).matrix("van", SZCZECIN_GDANSK);

        assertThat(local.distanceM()[0][1]).isEqualTo(spec.distanceM()[0][1]);
        assertThat(local.durationS()[0][1]).isCloseTo(spec.durationS()[0][1] * 60 / 80, within(1e-6));
    }
}
