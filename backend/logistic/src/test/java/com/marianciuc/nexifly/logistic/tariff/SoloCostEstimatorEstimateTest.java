package com.marianciuc.nexifly.logistic.tariff;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.crew.CrewRatesService;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.load.LoadResult;
import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.routing.HaversineMatrixProvider;
import com.marianciuc.nexifly.logistic.routing.RoutingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * C_solo of one shipment (vault 21 §7): smallest feasible type of the catalogue, nearest depot, depot → pickup →
 * drop-off → depot on the road matrix of the type's profile, priced with the trip cost formula.
 */
class SoloCostEstimatorEstimateTest {

    private static final GeoPoint SZC = new GeoPoint(53.4129, 14.5869);
    private static final GeoPoint WAW = new GeoPoint(52.3069, 21.0333);
    private static final GeoPoint POLICE = new GeoPoint(53.5521, 14.5718);
    private static final GeoPoint STARGARD = new GeoPoint(53.3367, 15.0499);

    private final CrewRatesService crewRates = mock(CrewRatesService.class);
    private final List<String> profiles = new ArrayList<>();
    private final List<List<GeoPoint>> requested = new ArrayList<>();
    /** Road matrix: 30 / 45 / 25 km and 30 / 50 / 25 min for depot → pickup → drop-off → depot. */
    private final RoutingService routing = new RoutingService((profile, points) -> {
        profiles.add(profile);
        requested.add(points);
        double[][] m = {{0, 30_000, 0}, {0, 0, 45_000}, {25_000, 0, 0}};
        double[][] s = {{0, 1800, 0}, {0, 0, 3000}, {1500, 0, 0}};
        return new DistanceMatrix(m, s, MatrixSource.GRAPHHOPPER);
    }, new HaversineMatrixProvider(), Clock.systemUTC(), Duration.ZERO);
    private final SoloCostEstimator estimator = new SoloCostEstimator(routing, crewRates);

    @BeforeEach
    void setUp() {
        when(crewRates.current(org.mockito.ArgumentMatchers.any())).thenReturn(TestTypes.crewRates());
    }

    private static DepotEn depot(String code, GeoPoint at) {
        DepotEn d = new DepotEn();
        d.setCode(code);
        d.setLat(at.lat());
        d.setLng(at.lng());
        return d;
    }

    private static LoadResult load(double kg, int floorUnits) {
        return new LoadResult(List.of(), kg, 1.0, floorUnits, 0.8, 1200, 1500);
    }

    @Test
    @DisplayName("300 kg / 2 pallets from Police: VAN from the Szczecin depot, km and time of the three legs")
    void smallestTypeNearestDepot() {
        SoloCostEstimator.Estimate est = estimator.estimate(load(300, 20), 2, POLICE, STARGARD,
                List.of(TestTypes.semi(), TestTypes.truck(), TestTypes.van()),
                List.of(depot("WAW1", WAW), depot("SZC1", SZC)));

        assertThat(est.type().getCode()).isEqualTo("VAN_3_5T");
        assertThat(est.depot().getCode()).isEqualTo("SZC1");
        assertThat(profiles).containsExactly("car");
        assertThat(requested.get(0)).containsExactly(SZC, POLICE, STARGARD);
        assertThat(est.km()).isEqualTo(100.0);
        assertThat(est.driveMinutes()).isEqualTo(105.0);
        // loading 15 + 2·2, unloading 10 + 2·2, check-in 2 × 2 min
        assertThat(est.loadMinutes()).isEqualTo(19.0);
        assertThat(est.unloadMinutes()).isEqualTo(14.0);
        assertThat(est.checkInMinutes()).isEqualTo(4.0);
        assertThat(est.breakMinutes()).isZero();
        assertThat(est.withinDailyLimits()).isTrue();
        assertThat(est.crewMode()).isEqualTo(CrewMode.SOLO);
        assertThat(est.matrixSource()).isEqualTo(MatrixSource.GRAPHHOPPER);
        assertThat(est.totalMinutes()).isEqualTo(142.0);
        // 120 + 100 km × 1.10 + 142/60 h × 55
        assertThat(est.cost()).isEqualByComparingTo(TariffCalculator.cost(TestTypes.van(), 100, 142));
        assertThat(est.cost()).isEqualByComparingTo(new BigDecimal("360.17"));
    }

    @Test
    @DisplayName("1.5 t needs the TRUCK (truck profile); optional types are never chosen")
    void heavierLoadTakesTheTruck() {
        VehicleTypeEn rental = TestTypes.type("VAN_XL", "VAN", 3000, 10, 6000, 2200, 2400, 30, "10.00", "0.10", "1.00", 0);
        rental.setOptional(true);

        SoloCostEstimator.Estimate est = estimator.estimate(load(1500, 20), 2, POLICE, STARGARD,
                List.of(rental, TestTypes.van(), TestTypes.truck()), List.of(depot("SZC1", SZC)));

        assertThat(est.type().getCode()).isEqualTo("TRUCK_12T");
        assertThat(profiles).containsExactly("truck");
    }

    @Test
    @DisplayName("no type carries the load → 422 LOAD_EXCEEDS_FLEET; no depot → 422 NO_DEPOT")
    void errors() {
        assertThatThrownBy(() -> estimator.estimate(load(30_000, 20), 2, POLICE, STARGARD, TestTypes.all(),
                List.of(depot("SZC1", SZC))))
                .isInstanceOfSatisfying(ValidationException.class,
                        e -> assertThat(e.getCode()).isEqualTo("LOAD_EXCEEDS_FLEET"));
        assertThatThrownBy(() -> estimator.estimate(load(300, 20), 2, POLICE, STARGARD, TestTypes.all(), List.of()))
                .isInstanceOfSatisfying(ValidationException.class, e -> assertThat(e.getCode()).isEqualTo("NO_DEPOT"));
        assertThat(profiles).isEmpty();
    }

    @Test
    @DisplayName("TariffCalculator edge cases: no shares, zero solo total, null ŝ, zero solo cost")
    void calculatorEdgeCases() {
        assertThat(TariffCalculator.allocate(new BigDecimal("10"), List.of())).isEmpty();
        assertThat(TariffCalculator.allocate(new BigDecimal("10.00"), List.of(BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO))).containsExactly(new BigDecimal("3.34"), new BigDecimal("3.33"), new BigDecimal("3.33"));
        assertThat(TariffCalculator.clamp(null)).isEqualByComparingTo("0");
        assertThat(TariffCalculator.savingsShare(BigDecimal.ZERO, BigDecimal.TEN)).isZero();
    }
}
