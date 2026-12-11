package com.marianciuc.nexifly.logistic.planning;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.NumberSequences;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.crew.CrewRatesService;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.Enums.RunStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.VehicleStatus;
import com.marianciuc.nexifly.logistic.domain.HandlingUnitEn;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.PlanningRunEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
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
import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.routing.HaversineMatrixProvider;
import com.marianciuc.nexifly.logistic.routing.RoutingService;
import com.marianciuc.nexifly.logistic.tariff.SoloCostEstimator;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A planning run end to end (vault 21 §6): pool → load + matrix → jsprit → EU 561 → DRAFT trips with stops, solo
 * costs, savings basis and unassigned reasons. Repositories are mocks, the solver is either the real jsprit one or a
 * scripted one (deterministic routes), the matrix the haversine fallback or a scripted hours table.
 */
class PlanningRunWorkerExecuteTest {

    private static final double H = 3600;
    private static final long RUN_ID = 77L;
    private static final LocalDate DATE = LocalDate.of(2026, 11, 27);
    private static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final Instant NOW = Instant.parse("2026-11-26T14:05:00Z");

    private static final GeoPoint SZC = new GeoPoint(53.4129, 14.5869);
    private static final GeoPoint POLICE = new GeoPoint(53.5521, 14.5718);
    private static final GeoPoint POLICE_NORTH = new GeoPoint(53.5800, 14.5800);
    private static final GeoPoint STARGARD = new GeoPoint(53.3367, 15.0499);
    private static final GeoPoint GRYFINO = new GeoPoint(53.2525, 14.4883);
    private static final GeoPoint WAW = new GeoPoint(52.3069, 21.0333);

    private final PlanningRunRepository runs = mock(PlanningRunRepository.class);
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final HandlingUnitRepository units = mock(HandlingUnitRepository.class);
    private final VehicleRepository vehicles = mock(VehicleRepository.class);
    private final VehicleTypeRepository types = mock(VehicleTypeRepository.class);
    private final DepotRepository depots = mock(DepotRepository.class);
    private final DriverRepository drivers = mock(DriverRepository.class);
    private final PickupPointRepository pickupPoints = mock(PickupPointRepository.class);
    private final TripRepository trips = mock(TripRepository.class);
    private final TripStopRepository stops = mock(TripStopRepository.class);
    private final NumberSequences sequences = mock(NumberSequences.class);
    private final CrewRatesService crewRates = mock(CrewRatesService.class);
    private final Json json = new Json(JsonMapper.builder().build());
    private final MutableClock clock = new MutableClock(NOW);
    private final LogisticsProperties props = new LogisticsProperties(CARRIER, null,
            new LogisticsProperties.Planning(null, null, 0, 1, 60, null, 0, 0, false), null, null, null);

    private final VehicleTypeEn van = TestTypes.van();
    private final VehicleTypeEn truck = TestTypes.truck();
    private final VehicleTypeEn semi = TestTypes.semi();

    private final List<ShipmentEn> pool = new ArrayList<>();
    private final List<VehicleEn> fleet = new ArrayList<>();
    private final List<DriverEn> driverList = new ArrayList<>();
    private final List<TripEn> busyTrips = new ArrayList<>();
    private final List<TripEn> savedTrips = new ArrayList<>();
    private final Map<UUID, List<TripStopEn>> savedStops = new HashMap<>();
    private final Map<UUID, List<HandlingUnitEn>> husByShipment = new HashMap<>();
    private PlanningRunEn run;

    @BeforeEach
    void setUp() {
        van.setCo2PerKm(0.25);
        truck.setCo2PerKm(0.6);
        truck.setSealRequired(true);
        semi.setCo2PerKm(0.9);
        VehicleTypeEn optionalVan = TestTypes.type("VAN_RENTAL", "VAN", 1100, 8, 4850, 2100, 2300, 23.4, "50.00",
                "0.50", "20.00", 9);
        optionalVan.setOptional(true);
        when(types.findAll()).thenReturn(List.of(van, truck, semi, optionalVan));
        when(depots.findByCarrierCompanyIdOrderByCode(CARRIER)).thenReturn(List.of(depot("SZC1", SZC),
                depot("WAW1", WAW)));
        when(vehicles.findByCarrierCompanyIdOrderByPlate(CARRIER)).thenReturn(fleet);
        when(drivers.findByCarrierCompanyIdOrderByName(CARRIER)).thenReturn(driverList);
        when(trips.findByCarrierCompanyIdAndTripDateAndStatusIn(eq(CARRIER), eq(DATE), any())).thenReturn(busyTrips);
        when(shipments.findByCarrierCompanyIdAndStatusAndPoolDateOrderByNumber(CARRIER,
                ShipmentStatus.READY_FOR_PLANNING, DATE)).thenReturn(pool);
        when(shipments.findById(any())).thenAnswer(inv -> pool.stream()
                .filter(s -> s.getId().equals(inv.getArgument(0))).findFirst());
        when(units.findByShipmentIdOrderBySeq(any())).thenAnswer(inv ->
                husByShipment.getOrDefault(inv.<UUID>getArgument(0), List.of()));
        AtomicLong tripSeq = new AtomicLong(420);
        when(sequences.next(any(), eq("TR"), anyLong())).thenAnswer(inv -> tripSeq.incrementAndGet());
        when(sequences.nextGlobal(eq("seal"), anyLong())).thenReturn(4_402_001L);
        when(trips.save(any())).thenAnswer(inv -> {
            savedTrips.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(stops.saveAll(any())).thenAnswer(inv -> {
            List<TripStopEn> list = new ArrayList<>();
            inv.<Iterable<TripStopEn>>getArgument(0).forEach(list::add);
            savedStops.put(list.get(0).getTripId(), list);
            return list;
        });
        when(crewRates.current(org.mockito.ArgumentMatchers.any())).thenReturn(TestTypes.crewRates());
        when(runs.findById(RUN_ID)).thenAnswer(inv -> Optional.ofNullable(run));
        run = newRun(new PlanningDtos.PlanningParams(10, "SZC1", List.of("VAN", "TRUCK"), false));
    }

    // ------------------------------------------------------------------------------------------- fixtures

    private PlanningRunEn newRun(PlanningDtos.PlanningParams params) {
        PlanningRunEn r = new PlanningRunEn();
        r.setId(RUN_ID);
        r.setCarrierCompanyId(CARRIER);
        r.setDeliveryDate(DATE);
        r.setStatus(RunStatus.QUEUED);
        r.setParams(json.write(params));
        return r;
    }

    private PlanningRunWorker worker(RoutingService routing, VrpSolver solver) {
        PlanningRunWorker w = new PlanningRunWorker(runs, shipments, units, vehicles, types, depots, drivers,
                pickupPoints, trips, stops, routing, solver, new SoloCostEstimator(routing, crewRates), sequences,
                props, json, clock, mock(PlatformTransactionManager.class));
        w.setCrewRates(crewRates);
        return w;
    }

    private static DepotEn depot(String code, GeoPoint at) {
        DepotEn d = new DepotEn();
        d.setId(UUID.randomUUID());
        d.setCarrierCompanyId(CARRIER);
        d.setCode(code);
        d.setLat(at.lat());
        d.setLng(at.lng());
        return d;
    }

    private VehicleEn vehicle(String plate, VehicleTypeEn type, String depot) {
        VehicleEn v = new VehicleEn();
        v.setId(UUID.randomUUID());
        v.setCarrierCompanyId(CARRIER);
        v.setPlate(plate);
        v.setTypeCode(type.getCode());
        v.setDescription(type.getLabel());
        v.setDepotCode(depot);
        fleet.add(v);
        return v;
    }

    private DriverEn driver(String name, String depot, DriverStatus status) {
        DriverEn d = new DriverEn();
        d.setId(UUID.randomUUID());
        d.setName(name);
        d.setSlug(name.toLowerCase());
        d.setDepotCode(depot);
        d.setStatus(status);
        driverList.add(d);
        return d;
    }

    private ShipmentEn shipment(String number, GeoPoint from, GeoPoint to, String city, double kg, String windowFrom,
                                String windowTo) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber(number);
        s.setKind(ShipmentKind.ORDER);
        s.setCarrierCompanyId(CARRIER);
        s.setSellerCompanyId(UUID.randomUUID());
        s.setSenderName("Sender " + number);
        s.setReceiverName("Buyer " + number);
        s.setPickupAddress("ul. Fabryczna 1, 72-010 Police");
        s.setPickupLat(from.lat());
        s.setPickupLng(from.lng());
        s.setDropoffAddress("ul. Rynek 1, " + city);
        s.setDropoffCity(city);
        s.setDropoffLat(to.lat());
        s.setDropoffLng(to.lng());
        s.setWindowFrom(TimeSupport.at(DATE, windowFrom));
        s.setWindowTo(TimeSupport.at(DATE, windowTo));
        s.setPoolDate(DATE);
        s.setWeightKg(kg);
        s.setVolumeM3(1.0);
        s.setFloorUnits(10);
        s.setLdm(0.4);
        s.setHuCount(1);
        s.setMaxHuLengthMm(1200);
        s.setMaxHuHeightMm(1500);
        s.setStatus(ShipmentStatus.READY_FOR_PLANNING);
        pool.add(s);
        return s;
    }

    private void pallets(ShipmentEn s, int count, int heightMm, double kg, boolean stackable) {
        List<HandlingUnitEn> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            HandlingUnitEn hu = new HandlingUnitEn();
            hu.setId(UUID.randomUUID());
            hu.setShipmentId(s.getId());
            hu.setSeq(i + 1);
            hu.setKind(HuKind.EUR);
            hu.setLengthMm(1200);
            hu.setWidthMm(800);
            hu.setHeightMm(heightMm);
            hu.setWeightKg(kg);
            hu.setStackable(stackable);
            list.add(hu);
        }
        husByShipment.put(s.getId(), list);
        s.setHuCount(count);
        s.setWeightKg(count * kg);
    }

    private List<PlanningDtos.UnassignedShipment> unassigned() {
        return json.read(run.getUnassigned(), new TypeReference<List<PlanningDtos.UnassignedShipment>>() {
        });
    }

    private List<String> ids(TripStopEn stop) {
        return json.strings(stop.getShipmentIds());
    }

    /** Solver stub: every job of the problem on one chosen vehicle, all pickups first, then the deliveries. */
    static final class ScriptedSolver extends VrpSolver {

        final List<VrpModel.Problem> calls = new ArrayList<>();
        private final Function<VrpModel.Problem, VrpModel.Solution> script;

        ScriptedSolver(Function<VrpModel.Problem, VrpModel.Solution> script) {
            this.script = script;
        }

        @Override
        public VrpModel.Solution solve(VrpModel.Problem problem) {
            calls.add(problem);
            return script.apply(problem);
        }

        static VrpModel.Solution allOn(VrpModel.Problem p, VrpModel.Vehicle v) {
            List<VrpModel.Activity> acts = new ArrayList<>();
            p.jobs().forEach(j -> acts.add(new VrpModel.Activity(j.id(), VrpModel.ActivityKind.PICKUP,
                    j.pickupLocation(), 0, 0)));
            p.jobs().forEach(j -> acts.add(new VrpModel.Activity(j.id(), VrpModel.ActivityKind.DELIVERY,
                    j.deliveryLocation(), 0, 0)));
            return new VrpModel.Solution(List.of(new VrpModel.Route(v.id(), v.earliestStartS(), 0, acts)), List.of(),
                    1, 5);
        }

        /** Multi-job problems on the most expensive vehicle (a poor plan), single jobs on the cheapest one. */
        static VrpModel.Solution poorThenCheap(VrpModel.Problem p) {
            Comparator<VrpModel.Vehicle> byFixed = Comparator.comparingDouble(VrpModel.Vehicle::fixedCost);
            VrpModel.Vehicle v = p.jobs().size() > 1 ? p.vehicles().stream().max(byFixed).orElseThrow()
                    : p.vehicles().stream().min(byFixed).orElseThrow();
            return allOn(p, v);
        }
    }

    /** Scripted road matrix: hours between known places (km = 70 × h), source GRAPHHOPPER. */
    private static RoutingService hoursRouting(List<GeoPoint> places, double[][] hours) {
        return new RoutingService((profile, points) -> {
            int n = points.size();
            double[][] dist = new double[n][n];
            double[][] time = new double[n][n];
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    double h = hours[indexOf(places, points.get(i))][indexOf(places, points.get(j))];
                    time[i][j] = h * H;
                    dist[i][j] = h * 70_000;
                }
            }
            return new DistanceMatrix(dist, time, MatrixSource.GRAPHHOPPER);
        }, new HaversineMatrixProvider(), clockOf(), java.time.Duration.ZERO);
    }

    private static java.time.Clock clockOf() {
        return java.time.Clock.systemUTC();
    }

    private static int indexOf(List<GeoPoint> places, GeoPoint p) {
        for (int i = 0; i < places.size(); i++) {
            if (GeoPoint.haversineMeters(places.get(i), p) < 5) {
                return i;
            }
        }
        throw new IllegalArgumentException("unknown point " + p);
    }

    // ------------------------------------------------------------------------------------------- tests

    @Test
    @DisplayName("real jsprit run: available fleet only, pre-unassigned loads/windows, DRAFT trips with ordered stops")
    void realSolverProposesDraftTrips() {
        VehicleEn vanA = vehicle("ZS 1001A", van, "SZC1");
        VehicleEn truckA = vehicle("ZS 2002T", truck, "SZC1");
        VehicleEn wawVan = vehicle("WA 3003W", van, "WAW1");                 // depot not selected
        VehicleEn semiA = vehicle("ZS 4004S", semi, "SZC1");                 // class not selected
        VehicleEn inService = vehicle("ZS 5005X", van, "SZC1");              // in the workshop on the date
        inService.setStatus(VehicleStatus.SERVICE);
        inService.setServiceUntil(DATE.plusDays(2));
        VehicleEn serviceDone = vehicle("ZS 6006Y", van, "SZC1");            // back from service before the date
        serviceDone.setStatus(VehicleStatus.SERVICE);
        serviceDone.setServiceUntil(DATE.minusDays(1));
        VehicleEn busy = vehicle("ZS 7007B", van, "SZC1");                   // already on a trip that day
        VehicleEn rental = new VehicleEn();
        rental.setId(UUID.randomUUID());
        rental.setPlate("ZS 8008R");
        rental.setTypeCode("VAN_RENTAL");
        rental.setDepotCode("SZC1");
        fleet.add(rental);                                                   // optional type, never planned
        DriverEn busyDriver = driver("Adam", "SZC1", DriverStatus.ACTIVE);
        TripEn other = new TripEn();
        other.setVehicleId(busy.getId());
        other.setDriverId(busyDriver.getId());
        busyTrips.add(other);
        driver("Bartek", "SZC1", DriverStatus.INVITED);
        DriverEn wawDriver = driver("Cezary", "WAW1", DriverStatus.ACTIVE);
        DriverEn szcDriver = driver("Damian", "SZC1", DriverStatus.ACTIVE);

        UUID warehouse = UUID.randomUUID();
        PickupPointEn point = new PickupPointEn();
        point.setWarehouseId(warehouse);
        point.setCode("POL-1");
        point.setWindowFrom(LocalTime.of(8, 0));
        point.setWindowTo(LocalTime.of(14, 0));
        when(pickupPoints.findById(warehouse)).thenReturn(Optional.of(point));

        ShipmentEn s1 = shipment("DST/2026/11/0001", POLICE, STARGARD, "Stargard", 0, "08:00", "16:00");
        pallets(s1, 2, 1200, 150, true);
        ShipmentEn s2 = shipment("DST/2026/11/0002", POLICE_NORTH, GRYFINO, "Gryfino", 240, "09:00", "15:00");
        s2.setWarehouseId(warehouse);
        s2.setCarryOver(1);
        ShipmentEn transfer = shipment("DST/2026/11/0003", POLICE, GRYFINO, "Gryfino", 100, "08:00", "16:00");
        transfer.setKind(ShipmentKind.TRANSFER);
        ShipmentEn heavy = shipment("DST/2026/11/0004", POLICE, STARGARD, "Stargard", 30_000, "08:00", "16:00");
        ShipmentEn tomorrow = shipment("DST/2026/11/0005", POLICE, GRYFINO, "", 100, "08:00", "16:00");
        tomorrow.setWindowFrom(TimeSupport.at(DATE.plusDays(1), "08:00"));
        tomorrow.setWindowTo(TimeSupport.at(DATE.plusDays(1), "16:00"));

        worker(RoutingService.fallbackOnly(), new VrpSolver()).execute(RUN_ID);

        assertThat(run.getStatus()).isEqualTo(RunStatus.PROPOSED);
        assertThat(run.getError()).isNull();
        assertThat(run.getProgress()).isNull();
        assertThat(run.getComputedAt()).isEqualTo(NOW);
        assertThat(run.getMatrixSource()).isEqualTo(MatrixSource.FALLBACK);
        assertThat(run.getShipmentsCount()).isEqualTo(4);                  // the backhaul transfer is excluded
        assertThat(unassigned()).extracting(PlanningDtos.UnassignedShipment::number, PlanningDtos.UnassignedShipment::reason)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(heavy.getNumber(), "Ładunek przekracza ładowność dostępnych pojazdów"),
                        org.assertj.core.groups.Tuple.tuple(tomorrow.getNumber(), "Okno dostawy poza zmianą w dniu planowania"));
        assertThat(unassigned()).filteredOn(u -> u.number().equals(tomorrow.getNumber()))
                .singleElement().satisfies(u -> assertThat(u.summary()).isEqualTo("Sender " + tomorrow.getNumber()
                        + " → Buyer " + tomorrow.getNumber()));

        assertThat(savedTrips).isNotEmpty().allSatisfy(t -> {
            assertThat(t.getStatus()).isEqualTo(TripStatus.DRAFT);
            assertThat(t.getRunId()).isEqualTo(RUN_ID);
            assertThat(t.getTripDate()).isEqualTo(DATE);
            assertThat(t.getNumber()).matches("TR-04\\d\\d");
            assertThat(t.getVehicleId()).isIn(vanA.getId(), truckA.getId(), serviceDone.getId());
            assertThat(t.getDepotCode()).isEqualTo("SZC1");
            assertThat(t.getPlannedKm()).isPositive();
            assertThat(t.getPlannedCost()).isPositive();
            assertThat(t.getCrewMode()).isEqualTo(CrewMode.SOLO);
        });
        assertThat(savedTrips).noneMatch(t -> List.of(wawVan.getId(), semiA.getId(), inService.getId(), busy.getId(),
                rental.getId()).contains(t.getVehicleId()));
        // Auto-assignment: active, free drivers of the vehicle's depot first; never the invited or the busy one.
        assertThat(savedTrips.get(0).getDriverId()).isEqualTo(szcDriver.getId());
        assertThat(savedTrips).extracting(TripEn::getDriverId).doesNotContain(busyDriver.getId())
                .doesNotHaveDuplicates();
        if (savedTrips.size() > 1) {
            assertThat(savedTrips.get(1).getDriverId()).isEqualTo(wawDriver.getId());
        }
        savedTrips.stream().filter(t -> t.getVehicleTypeCode().equals(truck.getCode()))
                .forEach(t -> assertThat(t.getPlannedSeal()).isEqualTo("PL4402001"));

        // Both plannable shipments are on exactly one trip, picked up before they are delivered.
        List<TripStopEn> allStops = savedStops.values().stream().flatMap(List::stream).toList();
        for (ShipmentEn s : List.of(s1, s2)) {
            String id = s.getId().toString();
            List<TripStopEn> withS = allStops.stream().filter(st -> ids(st).contains(id)).toList();
            assertThat(withS).hasSize(2);
            TripStopEn pickup = withS.stream().filter(st -> st.getKind() == StopKind.PICKUP).findFirst().orElseThrow();
            TripStopEn delivery = withS.stream().filter(st -> st.getKind() == StopKind.DELIVERY).findFirst().orElseThrow();
            assertThat(pickup.getTripId()).isEqualTo(delivery.getTripId());
            assertThat(pickup.getSeq()).isLessThan(delivery.getSeq());
            assertThat(delivery.getEta().compareTo(delivery.getWindowTo())).isLessThanOrEqualTo(0);
        }
        TripStopEn s2Pickup = allStops.stream().filter(st -> st.getKind() == StopKind.PICKUP
                && ids(st).contains(s2.getId().toString())).findFirst().orElseThrow();
        assertThat(s2Pickup.getPlace()).isEqualTo("POL-1");
        assertThat(s2Pickup.getWindowFrom()).isEqualTo("08:00");
        assertThat(s2Pickup.getWindowTo()).isEqualTo("14:00");
        TripStopEn s2Delivery = allStops.stream().filter(st -> st.getKind() == StopKind.DELIVERY
                && ids(st).contains(s2.getId().toString())).findFirst().orElseThrow();
        assertThat(s2Delivery.getPlace()).isEqualTo("Gryfino");
        assertThat(s2Delivery.getWindowFrom()).isEqualTo("09:00");
        assertThat(s2Delivery.getWindowTo()).isEqualTo("15:00");

        // Savings basis: Σ C_solo over the planned shipments; plan cost = Σ trip costs; never above without a warning.
        assertThat(s1.getSoloCost()).isPositive();
        assertThat(s2.getSoloCost()).isPositive();
        assertThat(heavy.getSoloCost()).isNull();                          // no type of the catalogue carries 30 t
        assertThat(run.getPlanCost()).isEqualByComparingTo(savedTrips.stream().map(TripEn::getPlannedCost)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        assertThat(run.getPlanKm()).isPositive();
        assertThat(run.getNaiveKm()).isPositive();
        assertThat(run.getCo2Kg()).isPositive();
        if (run.getCostWarning() == null) {
            assertThat(run.getPlanCost()).isLessThanOrEqualTo(run.getSoloCost());
        }
        assertThat(run.getPlanBasis()).isIn("VRP", "SOLO_TRIPS");
        // Busy vehicle and its driver were looked up for the date.
        verify(trips, org.mockito.Mockito.atLeastOnce()).findByCarrierCompanyIdAndTripDateAndStatusIn(eq(CARRIER),
                eq(DATE), any());
    }

    @Test
    @DisplayName("no available vehicle in the selected depots → FAILED with the reason, progress cleared")
    void noFleetFailsTheRun() {
        vehicle("WA 3003W", van, "WAW1");
        shipment("DST/2026/11/0001", POLICE, STARGARD, "Stargard", 200, "08:00", "16:00");

        worker(RoutingService.fallbackOnly(), new VrpSolver()).execute(RUN_ID);

        assertThat(run.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(run.getError()).isEqualTo("Brak dostępnych pojazdów w wybranych bazach");
        assertThat(run.getProgress()).isNull();
        assertThat(run.getComputedAt()).isEqualTo(NOW);
        verify(trips, never()).save(any());
    }

    @Test
    @DisplayName("a run that disappeared is not touched (no exception escapes the worker)")
    void missingRunIsIgnored() {
        run = null;

        worker(RoutingService.fallbackOnly(), new VrpSolver()).execute(RUN_ID);

        verify(trips, never()).save(any());
    }

    @Test
    @DisplayName("every shipment pre-unassigned → PROPOSED without trips, plan cost 0, solver not called")
    void nothingToSolve() {
        vehicle("ZS 1001A", van, "SZC1");
        ShipmentEn tooBig = shipment("DST/2026/11/0009", POLICE, STARGARD, "Stargard", 5_000, "08:00", "16:00");
        ScriptedSolver solver = new ScriptedSolver(p -> {
            throw new AssertionError("solver must not run");
        });

        worker(RoutingService.fallbackOnly(), solver).execute(RUN_ID);

        assertThat(run.getStatus()).isEqualTo(RunStatus.PROPOSED);
        assertThat(solver.calls).isEmpty();
        assertThat(savedTrips).isEmpty();
        assertThat(run.getPlanCost()).isEqualByComparingTo("0");
        assertThat(run.getCostWarning()).isNull();
        assertThat(unassigned()).extracting(PlanningDtos.UnassignedShipment::number).containsExactly(tooBig.getNumber());
        // The van cannot carry 5 t: its solo cost is priced on the catalogue (TRUCK), informative only.
        assertThat(tooBig.getSoloCost()).isPositive();
        assertThat(run.getSoloCost()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("one warehouse, one receiver town: activities merge into one stop each, delivery window narrowed")
    void consecutiveActivitiesAtOnePlaceMerge() {
        VehicleEn vanA = vehicle("ZS 1001A", van, "SZC1");
        driver("Damian", "SZC1", DriverStatus.ACTIVE);
        ShipmentEn a = shipment("DST/2026/11/0011", POLICE, GRYFINO, "Gryfino", 200, "08:00", "16:00");
        ShipmentEn b = shipment("DST/2026/11/0012", POLICE, GRYFINO, "Gryfino", 300, "09:00", "14:00");
        b.setWarehouseId(UUID.randomUUID());                                // unknown pickup point → default window
        ScriptedSolver solver = new ScriptedSolver(p -> ScriptedSolver.allOn(p, p.vehicles().get(0)));

        worker(RoutingService.fallbackOnly(), solver).execute(RUN_ID);

        assertThat(savedTrips).singleElement().satisfies(t -> {
            assertThat(t.getVehicleId()).isEqualTo(vanA.getId());
            assertThat(t.getPlate()).isEqualTo("ZS 1001A");
            assertThat(t.getPeakWeightKg()).isEqualTo(500);
            assertThat(t.getPeakLdm()).isEqualTo(0.8);
            assertThat(t.getPlannedSeal()).isNull();                        // vans carry no seal
            assertThat(t.getDriverName()).isEqualTo("Damian");
            assertThat(t.getBreakMinutes()).isZero();
            assertThat(t.getDrivingMinutes()).isPositive();
            assertThat(t.getRestPlan()).isNull();
            assertThat(t.getCrewExtraCost()).isEqualByComparingTo("0");
        });
        List<TripStopEn> list = savedStops.get(savedTrips.get(0).getId());
        assertThat(list).hasSize(2);
        TripStopEn pickup = list.get(0);
        TripStopEn delivery = list.get(1);
        assertThat(pickup.getKind()).isEqualTo(StopKind.PICKUP);
        assertThat(pickup.getSeq()).isEqualTo(1);
        assertThat(ids(pickup)).containsExactly(a.getId().toString(), b.getId().toString());
        assertThat(pickup.getPallets()).isEqualTo(2);
        assertThat(pickup.getWeightKg()).isEqualTo(500);
        assertThat(pickup.getWindowFrom()).isEqualTo("07:00");
        assertThat(pickup.getWindowTo()).isEqualTo("16:00");
        assertThat(pickup.getPlace()).isNull();
        assertThat(pickup.getLegKm()).isPositive();
        assertThat(delivery.getKind()).isEqualTo(StopKind.DELIVERY);
        assertThat(delivery.getSeq()).isEqualTo(2);
        assertThat(ids(delivery)).containsExactly(a.getId().toString(), b.getId().toString());
        assertThat(delivery.getWindowFrom()).isEqualTo("09:00");          // max of the froms
        assertThat(delivery.getWindowTo()).isEqualTo("14:00");            // min of the tos
        assertThat(delivery.getCompany()).isEqualTo("Buyer " + a.getNumber());
        // km of the trip = legs + the way back; the empty running is depot → first stop + last stop → depot.
        TripEn trip = savedTrips.get(0);
        assertThat(trip.getPlannedKm()).isGreaterThan(pickup.getLegKm() + delivery.getLegKm());
        double legs = pickup.getLegKm() + delivery.getLegKm();
        assertThat(PlanningRunService.emptyKm(trip, list)).isEqualTo(
                Math.round((pickup.getLegKm() + (trip.getPlannedKm() - legs)) * 10) / 10.0);
        assertThat(PlanningRunService.emptyKm(trip, List.of())).isZero();
        assertThat(run.getPlanBasis()).isEqualTo("VRP");
        assertThat(run.getSolveMillis()).isEqualTo(5L);
    }

    @Test
    @DisplayName("FloorPackingCheck fails → the vehicle loses 10 % of its pallet places per re-solve (≤ 2 re-solves)")
    void floorCheckReducesPalletPlaces() {
        VehicleTypeEn shortVan = TestTypes.type("VAN_SHORT", "VAN", 1100, 8, 2500, 2100, 2300, 23.4, "120.00", "1.10",
                "55.00", 1);
        when(types.findAll()).thenReturn(List.of(shortVan, truck));
        vehicle("ZS 1001A", shortVan, "SZC1");
        ShipmentEn s = shipment("DST/2026/11/0021", POLICE, STARGARD, "Stargard", 0, "08:00", "16:00");
        pallets(s, 6, 1000, 100, false);                                   // 3 rows × 1200 mm > 2500 mm body
        ScriptedSolver solver = new ScriptedSolver(p -> ScriptedSolver.allOn(p, p.vehicles().get(0)));

        worker(RoutingService.fallbackOnly(), solver).execute(RUN_ID);

        assertThat(solver.calls).hasSizeGreaterThanOrEqualTo(3);
        assertThat(solver.calls.subList(0, 3)).extracting(p -> p.vehicles().get(0).capacity()[1])
                .containsExactly(80, 72, 64);
        assertThat(solver.calls.get(1).timeLimitMs()).isGreaterThanOrEqualTo(PlanningRunWorker.MIN_RESOLVE_MS)
                .isLessThanOrEqualTo(solver.calls.get(0).timeLimitMs());
        assertThat(solver.calls.get(0).timeLimitMs()).isEqualTo(1_000L);   // min(params 10 s, max 1 s)
        assertThat(solver.calls.get(0).maxIterations()).isEqualTo(60);
        assertThat(run.getStatus()).isEqualTo(RunStatus.PROPOSED);
    }

    @Test
    @DisplayName("Szczecin → far receiver (11.5 h driving): overnight rest planned, allowance in the trip cost")
    void overnightCrewPlanIsPersisted() {
        GeoPoint far = new GeoPoint(54.3520, 18.6466);
        RoutingService routing = hoursRouting(List.of(SZC, POLICE, far), new double[][]{{0, 1, 5.5}, {1, 0, 5},
                {5.5, 5, 0}});
        vehicle("ZS 1001A", van, "SZC1");
        ShipmentEn s = shipment("DST/2026/11/0031", POLICE, far, "Gdańsk", 300, "08:00", "16:00");
        ScriptedSolver solver = new ScriptedSolver(p -> ScriptedSolver.allOn(p, p.vehicles().get(0)));

        worker(routing, solver).execute(RUN_ID);

        assertThat(run.getStatus()).isEqualTo(RunStatus.PROPOSED);
        assertThat(run.getMatrixSource()).isEqualTo(MatrixSource.GRAPHHOPPER);
        TripEn trip = savedTrips.stream().reduce((x, y) -> y).orElseThrow();
        assertThat(trip.getCrewMode()).isEqualTo(CrewMode.OVERNIGHT_REST);
        assertThat(trip.getRestMinutes()).isEqualTo(660);
        assertThat(trip.getCrewExtraCost()).isEqualByComparingTo("180.00");
        assertThat(trip.getPlannedKm()).isEqualTo(805.0);                 // (1 + 5 + 5.5) h × 70 km/h
        assertThat(trip.getPlannedDurationMin()).isGreaterThan(20 * 60);  // rest included in the duration
        assertThat(trip.getBreakMinutes()).isGreaterThanOrEqualTo(45);
        JsonNode plan = json.tree(trip.getRestPlan());
        assertThat(plan.path("mode").asString()).isEqualTo("OVERNIGHT_REST");
        assertThat(plan.path("rests")).hasSize(1);
        JsonNode rest = plan.path("rests").get(0);
        assertThat(rest.path("toDepot").asBoolean()).isTrue();             // taken on the way back
        assertThat(rest.path("beforeStop").isNull()).isTrue();
        assertThat(rest.path("durationMin").asInt()).isEqualTo(660);
        assertThat(rest.path("reduced").asBoolean()).isFalse();
        assertThat(s.getSoloCost()).isPositive();
        assertThat(run.getUnassigned()).isEqualTo("[]");
    }

    @Test
    @DisplayName("no EU 561 remedy fits the delivery window → the shipment is unassigned with the HOS reason")
    void infeasibleHoursOfServiceUnassigns() {
        GeoPoint far = new GeoPoint(50.0412, 21.9991);
        RoutingService routing = hoursRouting(List.of(SZC, POLICE, far), new double[][]{{0, 1, 1}, {1, 0, 21},
                {1, 21, 0}});
        vehicle("ZS 1001A", van, "SZC1");
        ShipmentEn s = shipment("DST/2026/11/0041", POLICE, far, "Rzeszów", 300, "08:00", "16:00");
        ScriptedSolver solver = new ScriptedSolver(p -> ScriptedSolver.allOn(p, p.vehicles().get(0)));

        worker(routing, solver).execute(RUN_ID);

        assertThat(run.getStatus()).isEqualTo(RunStatus.PROPOSED);
        assertThat(savedTrips).isEmpty();
        assertThat(unassigned()).singleElement().satisfies(u -> {
            assertThat(u.number()).isEqualTo(s.getNumber());
            assertThat(u.reason()).isEqualTo(HoursOfServiceCheck.REASON);
            assertThat(u.summary()).isEqualTo("Sender " + s.getNumber() + " → Rzeszów");
        });
        assertThat(run.getPlanCost()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("a job jsprit cannot insert is unassigned as 'no vehicle for windows and capacity'")
    void solverUnassignedJob() {
        vehicle("ZS 1001A", van, "SZC1");
        ShipmentEn s = shipment("DST/2026/11/0051", POLICE, STARGARD, "", 300, "08:00", "16:00");
        ScriptedSolver solver = new ScriptedSolver(p -> new VrpModel.Solution(List.of(),
                p.jobs().stream().map(VrpModel.Job::id).toList(), 0, 3));

        worker(RoutingService.fallbackOnly(), solver).execute(RUN_ID);

        assertThat(savedTrips).isEmpty();
        assertThat(unassigned()).singleElement().satisfies(u -> {
            assertThat(u.reason()).isEqualTo("Brak pojazdu, który obsłuży okna czasowe i ładowność");
            assertThat(u.summary()).isEqualTo("Sender " + s.getNumber() + " → Buyer " + s.getNumber());
        });
        // Unassigned shipments get an informative solo cost but are not part of Σ C_solo.
        assertThat(s.getSoloCost()).isPositive();
        assertThat(run.getSoloCost()).isEqualByComparingTo("0");
        assertThat(run.getNaiveKm()).isZero();
    }

    @Test
    @DisplayName("a VRP plan above the solo estimate is replaced by the cheaper solo trips (basis SOLO_TRIPS)")
    void costlierPlanIsReplacedBySoloTrips() {
        VehicleEn semiA = vehicle("ZS 0001S", semi, "SZC1");
        VehicleEn vanA = vehicle("ZS 1001A", van, "SZC1");
        VehicleEn vanB = vehicle("ZS 1002B", van, "SZC1");
        run = newRun(new PlanningDtos.PlanningParams(10, "SZC1", List.of("VAN", "SEMI"), true));
        ShipmentEn a = shipment("DST/2026/11/0061", POLICE, STARGARD, "Stargard", 200, "08:00", "16:00");
        ShipmentEn b = shipment("DST/2026/11/0062", POLICE, GRYFINO, "Gryfino", 200, "08:00", "16:00");
        b.setKind(ShipmentKind.TRANSFER);                                  // backhauls included this time
        ScriptedSolver solver = new ScriptedSolver(ScriptedSolver::poorThenCheap);

        worker(RoutingService.fallbackOnly(), solver).execute(RUN_ID);

        assertThat(run.getShipmentsCount()).isEqualTo(2);
        assertThat(run.getPlanBasis()).isEqualTo("SOLO_TRIPS");
        assertThat(run.getCostWarning()).isNull();
        assertThat(savedTrips).hasSize(2).extracting(TripEn::getVehicleId)
                .containsExactlyInAnyOrder(vanA.getId(), vanB.getId()).doesNotContain(semiA.getId());
        // Solo trips are the baseline: each shipment's solo cost is its own trip's cost → savings 0.
        assertThat(run.getPlanCost()).isEqualByComparingTo(run.getSoloCost());
        BigDecimal soloSum = a.getSoloCost().add(b.getSoloCost());
        assertThat(soloSum).isEqualByComparingTo(run.getSoloCost());
        assertThat(savedTrips).extracting(TripEn::getRouteSlot).containsExactly(1, 2);
    }
}
