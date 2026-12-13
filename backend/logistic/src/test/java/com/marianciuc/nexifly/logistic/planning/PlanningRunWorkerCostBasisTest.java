package com.marianciuc.nexifly.logistic.planning;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.NumberSequences;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.crew.CrewRatesService;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PlanningRunRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.load.LoadResult;
import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.routing.HaversineMatrixProvider;
import com.marianciuc.nexifly.logistic.routing.RoutingService;
import com.marianciuc.nexifly.logistic.tariff.SoloCostEstimator;
import com.marianciuc.nexifly.logistic.tariff.TariffCalculator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Savings on a consistent basis (root cause of run 1188, plan 3856.43 > solo 3472.41): the solo cost uses the fleet's
 * actual (type, depot) pairs, and a VRP plan above the solo estimate is replaced by the executable solo trips when
 * those are cheaper — a run is never proposed more expensive than its solo trips without a warning.
 */
class PlanningRunWorkerCostBasisTest {

    private static final double H = 3600;
    // 0 depot SZC1, 1 Police (warehouse), 2 Stargard, 3 Gryfino
    private static final List<GeoPoint> POINTS = List.of(new GeoPoint(53.4129, 14.5869), new GeoPoint(53.5521, 14.5718),
            new GeoPoint(53.3367, 15.0499), new GeoPoint(53.2525, 14.4883));

    private final CrewRatesService crewRates = mock(CrewRatesService.class);
    private PlanningRunWorker worker;

    private final VehicleTypeEn van = TestTypes.van();
    private final VehicleTypeEn truck = TestTypes.truck();
    private final VehicleTypeEn semi = TestTypes.semi();

    @BeforeEach
    void setUp() {
        worker = new PlanningRunWorker(mock(PlanningRunRepository.class), mock(ShipmentRepository.class),
                mock(HandlingUnitRepository.class), mock(VehicleRepository.class), mock(VehicleTypeRepository.class),
                mock(DepotRepository.class), mock(DriverRepository.class), mock(PickupPointRepository.class),
                mock(TripRepository.class), mock(TripStopRepository.class), mock(RoutingService.class), new VrpSolver(),
                mock(SoloCostEstimator.class), mock(NumberSequences.class),
                new LogisticsProperties(null, null, null, null, null, null), mock(Json.class), Clock.systemUTC(),
                mock(PlatformTransactionManager.class));
        when(crewRates.current(org.mockito.ArgumentMatchers.any())).thenReturn(TestTypes.crewRates());
        worker.setCrewRates(crewRates);
    }

    private static DepotEn depot(String code, GeoPoint at) {
        DepotEn d = new DepotEn();
        d.setId(UUID.randomUUID());
        d.setCode(code);
        d.setLat(at.lat());
        d.setLng(at.lng());
        return d;
    }

    private static VehicleEn vehicle(VehicleTypeEn type, String depot) {
        VehicleEn v = new VehicleEn();
        v.setId(UUID.randomUUID());
        v.setTypeCode(type.getCode());
        v.setDepotCode(depot);
        v.setPlate(type.getCode() + "-" + depot);
        return v;
    }

    private static VrpModel.Vehicle vrp(VehicleEn v, VehicleTypeEn t) {
        return new VrpModel.Vehicle(v.getId().toString(), t.getProfile(), 0, new int[]{(int) (t.getPayloadKg() * 0.95),
                t.getPallets() * 10, 60_000}, t.getFixedCost().doubleValue(), t.getRatePerKm().doubleValue(),
                t.getRatePerHour().doubleValue(), 6 * H, 19 * H);
    }

    private static VrpModel.Job job(String id, int from, int to) {
        return new VrpModel.Job(id, from, to, new int[]{300, 10, 1300}, 7 * H, 16 * H, 8 * H, 16 * H, 17 * 60, 12 * 60, 2);
    }

    private PlanningRunWorker.Prepared prepared(List<VehicleEn> fleet, List<VrpModel.Job> jobs) {
        Map<String, VehicleTypeEn> types = Map.of(van.getCode(), van, truck.getCode(), truck, semi.getCode(), semi);
        Map<String, DepotEn> depots = Map.of("SZC1", depot("SZC1", POINTS.get(0)), "WAW1",
                depot("WAW1", new GeoPoint(52.3069, 21.0333)));
        Map<String, DistanceMatrix> matrices = Map.of("car", new HaversineMatrixProvider().matrix("car", POINTS),
                "truck", new HaversineMatrixProvider().matrix("truck", POINTS));
        List<VrpModel.Vehicle> vehicles = fleet.stream().map(v -> vrp(v, types.get(v.getTypeCode()))).toList();
        VrpModel.Problem problem = new VrpModel.Problem(vehicles, jobs, matrices, 2_000, 200);
        return new PlanningRunWorker.Prepared(null, LocalDate.of(2026, 11, 27), List.of(), Map.of(), fleet, types, depots,
                POINTS, matrices, MatrixSource.FALLBACK, problem, Map.of(), 2);
    }

    private static LoadResult load(double kg, int floorUnits) {
        return new LoadResult(List.of(), kg, 1.0, floorUnits, floorUnits / 10.0 * 0.4, 1200, 1500);
    }

    @Test
    @DisplayName("1188: the solo estimate only prices (type, depot) pairs the fleet has — no TRUCK from SZC1")
    void soloOptionsFollowTheFleet() {
        // SZC1 has only SEMIs; the catalogue's smallest feasible type for 1180 kg (TRUCK_12T) is based in WAW1.
        List<VehicleEn> fleet = List.of(vehicle(semi, "SZC1"), vehicle(semi, "SZC1"), vehicle(truck, "WAW1"),
                vehicle(van, "WAW1"));
        PlanningRunWorker.Prepared p = prepared(fleet, List.of());

        List<PlanningRunWorker.SoloOption> options = PlanningRunWorker.soloOptions(p, load(1180, 20),
                List.of(van, truck, semi), List.copyOf(p.depotByCode().values()));

        assertThat(options).extracting(Object::toString).containsExactlyInAnyOrder("SEMI_13_6@SZC1", "TRUCK_12T@WAW1");

        List<PlanningRunWorker.SoloOption> none = PlanningRunWorker.soloOptions(p, load(30_000, 20),
                List.of(van, truck, semi), List.copyOf(p.depotByCode().values()));
        assertThat(none).singleElement().satisfies(o -> {
            assertThat(o.toString()).isEqualTo("catalogue");
            assertThat(o.types()).hasSize(3);
        });
    }

    @Test
    @DisplayName("a VRP plan above the solo estimate is replaced by cheaper solo trips (basis SOLO_TRIPS, savings 0)")
    void costlierVrpPlanFallsBackToSoloTrips() {
        VehicleEn semiV = vehicle(semi, "SZC1");
        List<VehicleEn> fleet = List.of(semiV, vehicle(van, "SZC1"), vehicle(van, "SZC1"));
        List<VrpModel.Job> jobs = List.of(job("A", 1, 2), job("B", 1, 3));
        PlanningRunWorker.Prepared p = prepared(fleet, jobs);
        // A poor "jsprit" result: both shipments on the SEMI (fixed 400 PLN, 4.20 PLN/km).
        VrpModel.Route onSemi = new VrpModel.Route(semiV.getId().toString(), 6 * H, 0, List.of(
                new VrpModel.Activity("A", VrpModel.ActivityKind.PICKUP, 1, 0, 0),
                new VrpModel.Activity("B", VrpModel.ActivityKind.PICKUP, 1, 0, 0),
                new VrpModel.Activity("A", VrpModel.ActivityKind.DELIVERY, 2, 0, 0),
                new VrpModel.Activity("B", VrpModel.ActivityKind.DELIVERY, 3, 0, 0)));
        PlanningRunWorker.HosOutcome vrp = worker.applyHoursOfService(p,
                new VrpModel.Solution(List.of(onSemi), List.of(), 0, 0));
        BigDecimal vrpCost = worker.routeCosts(p, vrp).get(0).cost();

        PlanningRunWorker.Guarded guarded = worker.guard(1, p, vrp, new BigDecimal("300.00"));

        assertThat(guarded.basis()).isEqualTo(PlanningRunWorker.PlanBasis.SOLO_TRIPS);
        assertThat(guarded.warning()).isNull();
        assertThat(guarded.hos().solution().routes()).hasSize(2)
                .noneMatch(r -> r.vehicleId().equals(semiV.getId().toString()));
        BigDecimal soloTrips = guarded.soloTrips().stream().map(PlanningRunWorker.RouteCost::cost)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(soloTrips).isLessThan(vrpCost);
        assertThat(guarded.soloTrips()).allSatisfy(rc -> assertThat(rc.jobIds()).hasSize(1));
    }

    @Test
    @DisplayName("a VRP plan below the estimate stays; route cost = trip cost formula (fixed + km + paid time)")
    void cheaperVrpPlanStays() {
        VehicleEn vanV = vehicle(van, "SZC1");
        PlanningRunWorker.Prepared p = prepared(List.of(vanV, vehicle(van, "SZC1")), List.of(job("A", 1, 2)));
        VrpModel.Solution solved = new VrpSolver().solve(p.problem());
        PlanningRunWorker.HosOutcome hos = worker.applyHoursOfService(p, solved);
        PlanningRunWorker.RouteCost rc = worker.routeCosts(p, hos).get(0);
        VrpModel.Route route = hos.solution().routes().get(0);

        PlanningRunWorker.Guarded guarded = worker.guard(1, p, hos, rc.cost().add(BigDecimal.ONE));

        assertThat(guarded.basis()).isEqualTo(PlanningRunWorker.PlanBasis.VRP);
        assertThat(guarded.soloTrips()).isNull();
        assertThat(guarded.hos()).isSameAs(hos);
        double minutes = (route.returnS() - route.departureS()) / 60.0;   // solo crew plan: the whole shift is paid
        assertThat(rc.cost()).isEqualByComparingTo(TariffCalculator.cost(van, rc.km(), minutes));
        // jsprit leaves at 06:00; the pickup window opens at 07:00 → the trip starts later instead of paying the wait.
        assertThat(route.departureS()).isGreaterThan(6 * H);
    }

    @Test
    @DisplayName("no solo-trip plan on this fleet (more shipments than vehicles) → VRP kept with PLAN_ABOVE_SOLO")
    void noSoloPlanFlagsTheRun() {
        VehicleEn vanV = vehicle(van, "SZC1");
        List<VrpModel.Job> jobs = List.of(job("A", 1, 2), job("B", 1, 3));
        PlanningRunWorker.Prepared p = prepared(List.of(vanV), jobs);
        PlanningRunWorker.HosOutcome hos = worker.applyHoursOfService(p, new VrpSolver().solve(p.problem()));

        PlanningRunWorker.Guarded guarded = worker.guard(1, p, hos, BigDecimal.ONE);

        assertThat(guarded.basis()).isEqualTo(PlanningRunWorker.PlanBasis.VRP);
        assertThat(guarded.warning()).isEqualTo(PlanningRunWorker.PLAN_ABOVE_SOLO);
        assertThat(guarded.hos()).isSameAs(hos);
    }
}
