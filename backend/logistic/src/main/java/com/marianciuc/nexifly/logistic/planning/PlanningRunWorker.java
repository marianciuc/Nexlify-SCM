package com.marianciuc.nexifly.logistic.planning;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.NumberSequences;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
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
import com.marianciuc.nexifly.logistic.crew.CrewRatesService;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner;
import com.marianciuc.nexifly.logistic.load.FloorPackingCheck;
import com.marianciuc.nexifly.logistic.load.HuSpec;
import com.marianciuc.nexifly.logistic.load.LoadResult;
import com.marianciuc.nexifly.logistic.load.VehicleTypeSelector;
import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.routing.RoutingService;
import com.marianciuc.nexifly.logistic.tariff.SoloCostEstimator;
import com.marianciuc.nexifly.logistic.tariff.TariffCalculator;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Executes one planning run (vault 21 §6): MATRIX (pool + load + road matrices) → SOLVING (jsprit) → PROPOSED with
 * DRAFT trips, solo costs and savings, or FAILED. Each phase commits so that the UI can poll the status.
 */
@Component
public class PlanningRunWorker {

    private static final Logger log = LoggerFactory.getLogger(PlanningRunWorker.class);
    private static final Set<TripStatus> BUSY = EnumSet.of(TripStatus.DRAFT, TripStatus.APPROVED, TripStatus.IN_PROGRESS);

    private final PlanningRunRepository runs;
    private final ShipmentRepository shipments;
    private final HandlingUnitRepository units;
    private final VehicleRepository vehicles;
    private final VehicleTypeRepository types;
    private final DepotRepository depots;
    private final DriverRepository drivers;
    private final PickupPointRepository pickupPoints;
    private final TripRepository trips;
    private final TripStopRepository stops;
    private final RoutingService routing;
    private final VrpSolver solver;
    private final SoloCostEstimator soloCost;
    private final NumberSequences sequences;
    private final LogisticsProperties props;
    private final Json json;
    private final Clock clock;
    private final TransactionTemplate tx;

    public PlanningRunWorker(PlanningRunRepository runs, ShipmentRepository shipments, HandlingUnitRepository units,
                             VehicleRepository vehicles, VehicleTypeRepository types, DepotRepository depots,
                             DriverRepository drivers, PickupPointRepository pickupPoints, TripRepository trips,
                             TripStopRepository stops, RoutingService routing, VrpSolver solver,
                             SoloCostEstimator soloCost, NumberSequences sequences, LogisticsProperties props,
                             Json json, Clock clock, PlatformTransactionManager txManager) {
        this.runs = runs;
        this.shipments = shipments;
        this.units = units;
        this.vehicles = vehicles;
        this.types = types;
        this.depots = depots;
        this.drivers = drivers;
        this.pickupPoints = pickupPoints;
        this.trips = trips;
        this.stops = stops;
        this.routing = routing;
        this.solver = solver;
        this.soloCost = soloCost;
        this.sequences = sequences;
        this.props = props;
        this.json = json;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    private CrewRatesService crewRates;

    /**
     * Editable crew rates (read once per run). Setter-injected (required) so that the constructor signature recorded
     * in the T-ARCH-01 freeze store stays unchanged.
     */
    @Autowired
    void setCrewRates(CrewRatesService crewRates) {
        this.crewRates = crewRates;
    }

    public void execute(long runId) {
        try {
            Prepared prepared = tx.execute(s -> prepare(runId));
            if (prepared == null) {
                return;
            }
            tx.executeWithoutResult(s -> phase(runId, RunStatus.SOLVING, 50));
            VrpModel.Solution solved = solveWithFloorCheck(prepared);
            HosOutcome hos = applyHoursOfService(prepared, solved);
            tx.executeWithoutResult(s -> persist(runId, prepared, hos));
        } catch (RuntimeException e) {
            log.error("Planning run {} failed", runId, e);
            tx.executeWithoutResult(s -> runs.findById(runId).ifPresent(r -> {
                r.setStatus(RunStatus.FAILED);
                r.setError(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                r.setProgress(null);
                r.setComputedAt(clock.instant());
            }));
        }
    }

    private void phase(long runId, RunStatus status, int progress) {
        PlanningRunEn run = runs.findById(runId).orElseThrow();
        run.setStatus(status);
        run.setProgress(progress);
    }

    /** Everything the solver needs, detached from the persistence context. */
    record Prepared(LocalDate date, List<ShipmentEn> pool, Map<UUID, LoadResult> loads, List<VehicleEn> fleet,
                    Map<String, VehicleTypeEn> typeByCode, Map<String, DepotEn> depotByCode, List<GeoPoint> points,
                    Map<String, DistanceMatrix> matrices, MatrixSource source, VrpModel.Problem problem,
                    Map<String, PlanningDtos.UnassignedShipment> preUnassigned, int timeLimitS) {
    }

    private Prepared prepare(long runId) {
        PlanningRunEn run = runs.findById(runId).orElseThrow();
        run.setStatus(RunStatus.MATRIX);
        run.setProgress(10);
        PlanningDtos.PlanningParams params = json.read(run.getParams(), PlanningDtos.PlanningParams.class);
        LocalDate date = run.getDeliveryDate();
        UUID carrier = run.getCarrierCompanyId();

        List<ShipmentEn> pool = shipments.findByCarrierCompanyIdAndStatusAndPoolDateOrderByNumber(carrier,
                        ShipmentStatus.READY_FOR_PLANNING, date).stream()
                .filter(s -> s.getKind() == ShipmentKind.ORDER || params.includeBackhauls())
                .toList();
        run.setShipmentsCount(pool.size());

        Set<String> depotCodes = new HashSet<>(List.of(params.depot().split("\\+")));
        Map<String, DepotEn> depotByCode = new LinkedHashMap<>();
        depots.findByCarrierCompanyIdOrderByCode(carrier).stream()
                .filter(d -> depotCodes.isEmpty() || depotCodes.contains(d.getCode()) || params.depot().isBlank())
                .forEach(d -> depotByCode.put(d.getCode(), d));
        Map<String, VehicleTypeEn> typeByCode = new HashMap<>();
        types.findAll().forEach(t -> typeByCode.put(t.getCode(), t));

        Set<UUID> busy = new HashSet<>();
        trips.findByCarrierCompanyIdAndTripDateAndStatusIn(carrier, date, BUSY)
                .forEach(t -> busy.add(t.getVehicleId()));
        List<VehicleEn> fleet = vehicles.findByCarrierCompanyIdOrderByPlate(carrier).stream()
                .filter(v -> depotByCode.containsKey(v.getDepotCode()))
                .filter(v -> params.vehicleTypes().contains(typeByCode.get(v.getTypeCode()).getPlanClass()))
                .filter(v -> !typeByCode.get(v.getTypeCode()).isOptional())
                .filter(v -> v.getStatus() != VehicleStatus.SERVICE
                        || (v.getServiceUntil() != null && v.getServiceUntil().isBefore(date)))
                .filter(v -> !busy.contains(v.getId()))
                .toList();
        if (fleet.isEmpty()) {
            throw new IllegalStateException("Brak dostępnych pojazdów w wybranych bazach");
        }

        // Locations: depots, pickups, drop-offs (deduplicated on ~1 m).
        List<GeoPoint> points = new ArrayList<>();
        Map<GeoPoint, Integer> index = new HashMap<>();
        java.util.function.Function<GeoPoint, Integer> loc = p -> index.computeIfAbsent(p.rounded(), k -> {
            points.add(k);
            return points.size() - 1;
        });
        Map<String, Integer> depotLoc = new HashMap<>();
        depotByCode.values().forEach(d -> depotLoc.put(d.getCode(), loc.apply(new GeoPoint(d.getLat(), d.getLng()))));

        Map<UUID, LoadResult> loads = new HashMap<>();
        Map<String, PlanningDtos.UnassignedShipment> preUnassigned = new LinkedHashMap<>();
        List<VrpModel.Job> jobs = new ArrayList<>();
        LocalTime shiftStart = props.planning().shiftStartTime();
        double shiftFrom = shiftStart.toSecondOfDay();
        double shiftTo = shiftFrom + props.planning().shiftHours() * 3600.0;
        // Vehicle routes may run to the hard 13 h limit; time above the 10 h target is overtime (vault 38 §3).
        double shiftHardTo = shiftFrom + props.planning().maxShiftHours() * 3600.0;
        for (ShipmentEn s : pool) {
            List<HandlingUnitEn> hus = units.findByShipmentIdOrderBySeq(s.getId());
            LoadResult load = LoadResult.of(hus.stream().map(h -> new HuSpec(h.getKind(), h.getLengthMm(),
                    h.getWidthMm(), h.getHeightMm(), h.getWeightKg(), h.isStackable(), 2)).toList());
            if (load.units().isEmpty()) {
                load = new LoadResult(List.of(), s.getWeightKg(), s.getVolumeM3(), s.getFloorUnits(), s.getLdm(),
                        s.getMaxHuLengthMm(), s.getMaxHuHeightMm());
            }
            loads.put(s.getId(), load);
            String summary = s.getSenderName() + " → " + (s.getDropoffCity().isBlank() ? s.getReceiverName() : s.getDropoffCity());
            LoadResult finalLoad = load;
            boolean fitsAny = fleet.stream().anyMatch(v -> VehicleTypeSelector.fits(typeByCode.get(v.getTypeCode()), finalLoad));
            if (!fitsAny) {
                preUnassigned.put(s.getId().toString(), new PlanningDtos.UnassignedShipment(s.getNumber(), summary,
                        "Ładunek przekracza ładowność dostępnych pojazdów"));
                continue;
            }
            double dFrom = Math.max(shiftFrom, TimeSupport.secondsOfDay(s.getWindowFrom(), date));
            double dTo = Math.min(shiftTo + 3600, TimeSupport.secondsOfDay(s.getWindowTo(), date));
            if (dTo <= dFrom) {
                preUnassigned.put(s.getId().toString(), new PlanningDtos.UnassignedShipment(s.getNumber(), summary,
                        "Okno dostawy poza zmianą w dniu planowania"));
                continue;
            }
            double[] pickupWindow = pickupWindow(s, shiftFrom, shiftTo);
            int hu = Math.max(1, load.units().size());
            jobs.add(new VrpModel.Job(s.getId().toString(),
                    loc.apply(new GeoPoint(s.getPickupLat(), s.getPickupLng())),
                    loc.apply(new GeoPoint(s.getDropoffLat(), s.getDropoffLng())),
                    new int[]{(int) Math.ceil(load.weightKg()), load.floorUnits(), load.volumeDm3()},
                    pickupWindow[0], pickupWindow[1], dFrom, dTo, (15 + 2.0 * hu) * 60, (10 + 2.0 * hu) * 60,
                    s.getCarryOver() > 0 ? 1 : 2));
        }

        List<VrpModel.Vehicle> vrpVehicles = new ArrayList<>();
        Set<String> profiles = new HashSet<>();
        for (VehicleEn v : fleet) {
            VehicleTypeEn t = typeByCode.get(v.getTypeCode());
            profiles.add(t.getProfile());
            vrpVehicles.add(new VrpModel.Vehicle(v.getId().toString(), t.getProfile(), depotLoc.get(v.getDepotCode()),
                    new int[]{(int) Math.floor(t.getPayloadKg() * 0.95), t.getPallets() * 10,
                            VehicleTypeSelector.capacityVolumeDm3(t)},
                    t.getFixedCost().doubleValue(), t.getRatePerKm().doubleValue(), t.getRatePerHour().doubleValue(),
                    shiftFrom, shiftHardTo));
        }
        Map<String, DistanceMatrix> matrices = new HashMap<>();
        MatrixSource source = MatrixSource.GRAPHHOPPER;
        for (String profile : profiles) {
            DistanceMatrix m = routing.matrix(profile, points);
            matrices.put(profile, m);
            if (m.source() == MatrixSource.FALLBACK) {
                source = MatrixSource.FALLBACK;
            }
        }
        run.setMatrixSource(source);
        run.setProgress(45);
        int timeLimitS = Math.min(params.timeLimitS(), props.planning().maxTimeLimitS());
        VrpModel.Problem problem = new VrpModel.Problem(vrpVehicles, jobs, matrices, timeLimitS * 1000L,
                props.planning().maxIterations());
        return new Prepared(date, pool, loads, fleet, typeByCode, depotByCode, points, matrices, source, problem,
                preUnassigned, timeLimitS);
    }

    private double[] pickupWindow(ShipmentEn s, double shiftFrom, double shiftTo) {
        if (s.getWarehouseId() != null) {
            PickupPointEn p = pickupPoints.findById(s.getWarehouseId()).orElse(null);
            if (p != null) {
                double from = Math.max(shiftFrom, p.getWindowFrom().toSecondOfDay());
                double to = Math.min(shiftTo, p.getWindowTo().toSecondOfDay());
                if (to > from) {
                    return new double[]{from, to};
                }
            }
        }
        return new double[]{shiftFrom, shiftTo};
    }

    /** FloorPackingCheck after the VRP: failing vehicles lose 10 % of their pallet places, ≤ 2 re-solves. */
    private VrpModel.Solution solveWithFloorCheck(Prepared p) {
        VrpModel.Problem problem = p.problem();
        if (problem.jobs().isEmpty()) {
            return new VrpModel.Solution(List.of(), List.of(), 0, 0);
        }
        VrpModel.Solution solution = solver.solve(problem);
        for (int attempt = 0; attempt < 2; attempt++) {
            Set<String> failing = new HashSet<>();
            for (VrpModel.Route route : solution.routes()) {
                VehicleEn v = p.fleet().stream().filter(x -> x.getId().toString().equals(route.vehicleId())).findFirst().orElseThrow();
                VehicleTypeEn t = p.typeByCode().get(v.getTypeCode());
                if (!FloorPackingCheck.check(peakUnits(route, p.loads()), t.getLengthMm(), t.getWidthMm(),
                        t.getHeightMm(), t.getPayloadKg()).ok()) {
                    failing.add(route.vehicleId());
                }
            }
            if (failing.isEmpty()) {
                return solution;
            }
            List<VrpModel.Vehicle> reduced = problem.vehicles().stream()
                    .map(v -> failing.contains(v.id()) ? new VrpModel.Vehicle(v.id(), v.profile(), v.depotLocation(),
                            new int[]{v.capacity()[0], (int) (v.capacity()[1] * 0.9), v.capacity()[2]}, v.fixedCost(),
                            v.perKm(), v.perHour(), v.earliestStartS(), v.latestArrivalS()) : v)
                    .toList();
            problem = new VrpModel.Problem(reduced, problem.jobs(), problem.matrices(), problem.timeLimitMs(),
                    problem.maxIterations());
            solution = solver.solve(problem);
        }
        return solution;
    }

    /**
     * Routes after {@link HoursOfServiceCheck}: re-timed with breaks; a route over the solo day gets the cheapest
     * feasible crew remedy (extended day, overnight rest, double crew); only otherwise do jobs move to unassigned.
     */
    record HosOutcome(VrpModel.Solution solution, Map<String, HoursOfServiceCheck.Result> byVehicle,
                      Set<String> removedJobs, Map<String, HoursOfServiceCheck.CrewPlan> crews,
                      CrewPlanner.Rates rates) {
    }

    HosOutcome applyHoursOfService(Prepared p, VrpModel.Solution solution) {
        Map<String, VrpModel.Job> jobs = new HashMap<>();
        p.problem().jobs().forEach(j -> jobs.put(j.id(), j));
        HoursOfServiceCheck.Rules rules = HoursOfServiceCheck.Rules.eu561(props.planning().shiftHours(),
                props.planning().maxShiftHours());
        CrewPlanner.Rules crewRules = CrewPlanner.Rules.eu561(props.planning().shiftHours(),
                props.planning().maxShiftHours());
        CrewPlanner.Rates rates = crewRates.current();
        List<VrpModel.Route> routes = new ArrayList<>();
        Map<String, HoursOfServiceCheck.Result> byVehicle = new HashMap<>();
        Map<String, HoursOfServiceCheck.CrewPlan> crews = new HashMap<>();
        Set<String> removed = new java.util.LinkedHashSet<>();
        for (VrpModel.Route route : solution.routes()) {
            VrpModel.Vehicle v = p.problem().vehicles().stream().filter(x -> x.id().equals(route.vehicleId()))
                    .findFirst().orElseThrow();
            HoursOfServiceCheck.CrewEnforced e = HoursOfServiceCheck.enforceWithCrew(route,
                    p.matrices().get(v.profile()), v.depotLocation(), jobs, rules, crewRules,
                    CrewPlanner.Costs.of(BigDecimal.valueOf(v.perHour()), rates));
            removed.addAll(e.removedJobs());
            if (e.plan() != null) {
                routes.add(e.plan().result().route());
                byVehicle.put(route.vehicleId(), e.plan().result());
                crews.put(route.vehicleId(), e.plan());
                if (e.plan().mode() != CrewMode.SOLO || e.plan().crew() != null) {
                    log.info("HoursOfServiceCheck: vehicle {} planned as {}", route.vehicleId(), e.plan().mode());
                }
            }
        }
        if (!removed.isEmpty()) {
            log.info("HoursOfServiceCheck moved {} shipment(s) to unassigned", removed.size());
        }
        List<String> unassigned = new ArrayList<>(solution.unassignedJobIds());
        unassigned.addAll(removed);
        return new HosOutcome(new VrpModel.Solution(routes, unassigned, solution.cost(), solution.solveMillis()),
                byVehicle, removed, crews, rates);
    }

    private static List<HuSpec> peakUnits(VrpModel.Route route, Map<UUID, LoadResult> loads) {
        List<HuSpec> onBoard = new ArrayList<>();
        List<HuSpec> peak = new ArrayList<>();
        double peakWeight = -1;
        for (VrpModel.Activity a : route.activities()) {
            LoadResult load = loads.get(UUID.fromString(a.jobId()));
            if (a.kind() == VrpModel.ActivityKind.PICKUP) {
                onBoard.addAll(load.units());
            } else {
                load.units().forEach(onBoard::remove);
            }
            double w = onBoard.stream().mapToDouble(HuSpec::weightKg).sum();
            if (w > peakWeight) {
                peakWeight = w;
                peak = new ArrayList<>(onBoard);
            }
        }
        return peak;
    }

    private void persist(long runId, Prepared p, HosOutcome hos) {
        VrpModel.Solution solution = hos.solution();
        PlanningRunEn run = runs.findById(runId).orElseThrow();
        Map<String, ShipmentEn> byId = new HashMap<>();
        p.pool().forEach(s -> byId.put(s.getId().toString(), shipments.findById(s.getId()).orElseThrow()));

        // Solo cost of every pool shipment with the actual warehouse and vehicle type (vault 21 §8).
        BigDecimal soloTotal = BigDecimal.ZERO;
        double naiveKm = 0;
        double naiveCo2 = 0;
        List<VehicleTypeEn> allTypes = new ArrayList<>(p.typeByCode().values());
        List<DepotEn> allDepots = new ArrayList<>(p.depotByCode().values());
        Set<String> unassignedIds = new HashSet<>(solution.unassignedJobIds());
        unassignedIds.addAll(p.preUnassigned().keySet());
        for (ShipmentEn s : byId.values()) {
            try {
                var est = soloCost.estimate(p.loads().get(s.getId()), s.getHuCount(),
                        new GeoPoint(s.getPickupLat(), s.getPickupLng()), new GeoPoint(s.getDropoffLat(), s.getDropoffLng()),
                        allTypes, allDepots);
                s.setSoloCost(est.cost());
                if (!unassignedIds.contains(s.getId().toString())) {
                    soloTotal = soloTotal.add(est.cost());
                    naiveKm += est.km();
                    naiveCo2 += est.km() * est.type().getCo2PerKm();
                }
            } catch (RuntimeException e) {
                log.debug("No solo cost for {}: {}", s.getNumber(), e.getMessage());
            }
        }

        // Drivers available per depot (auto-assignment; the dispatcher can change it in DLG-405).
        Set<UUID> busyDrivers = new HashSet<>();
        trips.findByCarrierCompanyIdAndTripDateAndStatusIn(run.getCarrierCompanyId(), p.date(), BUSY)
                .forEach(t -> busyDrivers.add(t.getDriverId()));
        List<DriverEn> freeDrivers = new ArrayList<>(drivers.findByCarrierCompanyIdOrderByName(run.getCarrierCompanyId())
                .stream().filter(d -> d.getStatus() == DriverStatus.ACTIVE && !busyDrivers.contains(d.getId())).toList());

        BigDecimal planTotal = BigDecimal.ZERO;
        double planKm = 0;
        double co2 = 0;
        int slot = 1;
        for (VrpModel.Route route : solution.routes()) {
            VehicleEn v = p.fleet().stream().filter(x -> x.getId().toString().equals(route.vehicleId())).findFirst().orElseThrow();
            VehicleTypeEn type = p.typeByCode().get(v.getTypeCode());
            DistanceMatrix m = p.matrices().get(type.getProfile());
            TripEn trip = new TripEn();
            trip.setId(UUID.randomUUID());
            trip.setNumber(String.format("TR-%04d", sequences.next("TR", 420)));
            trip.setCarrierCompanyId(run.getCarrierCompanyId());
            trip.setRunId(runId);
            trip.setTripDate(p.date());
            trip.setRouteSlot(((slot++ - 1) % 8) + 1);
            trip.setStatus(TripStatus.DRAFT);
            trip.setVehicleId(v.getId());
            trip.setPlate(v.getPlate());
            trip.setVehicleTypeCode(type.getCode());
            trip.setVehicleDescription(v.getDescription());
            trip.setDepotCode(v.getDepotCode());
            trip.setStartTime(TimeSupport.hhmm(route.departureS()));
            if (type.isSealRequired()) {
                trip.setPlannedSeal(String.format("PL%07d", sequences.next("seal", 4_402_000)));
            }
            freeDrivers.stream().filter(d -> v.getDepotCode().equals(d.getDepotCode())).findFirst()
                    .or(() -> freeDrivers.stream().findFirst())
                    .ifPresent(d -> {
                        trip.setDriverId(d.getId());
                        trip.setDriverName(d.getName());
                        freeDrivers.remove(d);
                    });
            trips.save(trip);

            int depotIdx = p.problem().vehicles().stream().filter(x -> x.id().equals(route.vehicleId())).findFirst()
                    .orElseThrow().depotLocation();
            HoursOfServiceCheck.Result hosResult = hos.byVehicle().get(route.vehicleId());
            Map<Integer, Integer> seqOfActivity = new HashMap<>();
            List<TripStopEn> tripStops = buildStops(trip, route, byId, p, m, depotIdx, hosResult, seqOfActivity);
            double km = 0;
            int prev = depotIdx;
            double load = 0;
            double peakWeight = 0;
            double ldmLoad = 0;
            double peakLdm = 0;
            for (TripStopEn s : tripStops) {
                km += s.getLegKm();
                int sign = s.getKind() == StopKind.PICKUP ? 1 : -1;
                for (String id : json.strings(s.getShipmentIds())) {
                    load += sign * byId.get(id).getWeightKg();
                    ldmLoad += sign * byId.get(id).getLdm();
                }
                peakWeight = Math.max(peakWeight, load);
                peakLdm = Math.max(peakLdm, ldmLoad);
            }
            int lastIdx = route.activities().get(route.activities().size() - 1).location();
            km += m.km(lastIdx, depotIdx);
            int duration = (int) Math.round((route.returnS() - route.departureS()) / 60.0);
            HoursOfServiceCheck.CrewPlan crew = hos.crews().get(route.vehicleId());
            // Daily rests are not paid as work; allowances / second driver come on top (CrewPlanner.Rates).
            double paidMinutes = crew == null ? duration : crew.paidMinutes();
            trip.setPlannedKm(Math.round(km * 10) / 10.0);
            trip.setPlannedDurationMin(duration);
            trip.setPlannedCost(TariffCalculator.cost(type, km, paidMinutes)
                    .add(TariffCalculator.overtimePremium(type, hosResult == null ? 0
                            : hos.rates().overtimePremiumMinutes(hosResult.overtimeS() / 60)))
                    .add(crew == null ? BigDecimal.ZERO : crew.extraCost()));
            applyCrew(trip, crew, seqOfActivity, route.activities().size());
            trip.setBreakMinutes(hosResult == null ? 0 : hosResult.breakMinutes());
            trip.setDrivingMinutes(hosResult == null ? null : (int) Math.round(hosResult.drivingS() / 60));
            trip.setPeakWeightKg(peakWeight);
            trip.setPeakLdm(Math.round(peakLdm * 100) / 100.0);
            stops.saveAll(tripStops);
            planTotal = planTotal.add(trip.getPlannedCost());
            planKm += km;
            co2 += km * type.getCo2PerKm();
        }

        List<PlanningDtos.UnassignedShipment> unassigned = new ArrayList<>(p.preUnassigned().values());
        for (String id : solution.unassignedJobIds()) {
            ShipmentEn s = byId.get(id);
            unassigned.add(new PlanningDtos.UnassignedShipment(s.getNumber(),
                    s.getSenderName() + " → " + (s.getDropoffCity().isBlank() ? s.getReceiverName() : s.getDropoffCity()),
                    hos.removedJobs().contains(id) ? HoursOfServiceCheck.REASON
                            : "Brak pojazdu, który obsłuży okna czasowe i ładowność"));
        }
        run.setUnassigned(json.write(unassigned));
        run.setSoloCost(soloTotal);
        run.setPlanCost(planTotal);
        run.setNaiveKm(Math.round(naiveKm * 10) / 10.0);
        run.setPlanKm(Math.round(planKm * 10) / 10.0);
        run.setCo2Kg(Math.round(co2 * 10) / 10.0);
        run.setNaiveCo2Kg(Math.round(naiveCo2 * 10) / 10.0);
        run.setSolveMillis(solution.solveMillis());
        run.setStatus(RunStatus.PROPOSED);
        run.setProgress(null);
        run.setComputedAt(clock.instant());
    }

    /** Crew mode, rest plan (JSON) and extra crew cost on the trip; rests reference the stop they precede. */
    private void applyCrew(TripEn trip, HoursOfServiceCheck.CrewPlan crew, Map<Integer, Integer> seqOfActivity,
                           int activities) {
        if (crew == null || crew.crew() == null) {
            trip.setCrewMode(CrewMode.SOLO);
            trip.setRestMinutes(0);
            trip.setRestPlan(null);
            trip.setCrewExtraCost(BigDecimal.ZERO);
            return;
        }
        CrewPlanner.Plan plan = crew.crew();
        List<Map<String, Object>> rests = new ArrayList<>();
        for (CrewPlanner.Pause r : plan.rests()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("beforeStop", r.leg() >= activities ? null : seqOfActivity.get(r.leg()));
            row.put("toDepot", r.leg() >= activities);
            row.put("atStop", r.atStop());
            row.put("startMin", (int) Math.round(r.startS() / 60));
            row.put("durationMin", (int) Math.round(r.durationS() / 60));
            row.put("reduced", r.kind() == CrewPlanner.PauseKind.REDUCED_REST);
            rests.add(row);
        }
        Map<String, Object> restPlan = new LinkedHashMap<>();
        restPlan.put("mode", crew.mode().name());
        restPlan.put("extendedDrivingDays", plan.extendedDays());
        restPlan.put("reducedRests", plan.reducedRests());
        restPlan.put("rests", rests);
        trip.setCrewMode(crew.mode());
        trip.setRestMinutes((int) Math.round(plan.restS() / 60));
        trip.setRestPlan(json.write(restPlan));
        trip.setCrewExtraCost(crew.extraCost());
    }

    private List<TripStopEn> buildStops(TripEn trip, VrpModel.Route route, Map<String, ShipmentEn> byId, Prepared p,
                                        DistanceMatrix m, int depotIdx, HoursOfServiceCheck.Result hos,
                                        Map<Integer, Integer> seqOfActivity) {
        List<TripStopEn> result = new ArrayList<>();
        TripStopEn current = null;
        int prevLoc = depotIdx;
        Map<Integer, Integer> breakBefore = new HashMap<>();
        if (hos != null) {
            hos.breaks().forEach(b -> breakBefore.merge(b.beforeActivity(), (int) Math.round(b.durationS() / 60), Integer::sum));
        }
        for (int ai = 0; ai < route.activities().size(); ai++) {
            VrpModel.Activity a = route.activities().get(ai);
            ShipmentEn s = byId.get(a.jobId());
            StopKind kind = a.kind() == VrpModel.ActivityKind.PICKUP ? StopKind.PICKUP : StopKind.DELIVERY;
            if (current != null && current.getKind() == kind && prevLoc == a.location()) {
                List<String> ids = json.strings(current.getShipmentIds());
                ids.add(s.getId().toString());
                current.setShipmentIds(json.write(ids));
                current.setPallets(current.getPallets() + s.getHuCount());
                current.setWeightKg(current.getWeightKg() + s.getWeightKg());
                narrowWindow(current, s, kind);
                seqOfActivity.put(ai, current.getSeq());
                continue;
            }
            current = new TripStopEn();
            current.setId(UUID.randomUUID());
            current.setTripId(trip.getId());
            current.setSeq(result.size() + 1);
            seqOfActivity.put(ai, current.getSeq());
            current.setKind(kind);
            GeoPoint point = p.points().get(a.location());
            current.setLat(point.lat());
            current.setLng(point.lng());
            current.setLegKm(Math.round(m.km(prevLoc, a.location()) * 10) / 10.0);
            current.setLegMinutes((int) Math.round(m.minutes(prevLoc, a.location())));
            current.setBreakBeforeMin(breakBefore.getOrDefault(ai, 0));
            current.setShipmentIds(json.write(List.of(s.getId().toString())));
            current.setPallets(s.getHuCount());
            current.setWeightKg(s.getWeightKg());
            if (kind == StopKind.PICKUP) {
                PickupPointEn pp = s.getWarehouseId() == null ? null : pickupPoints.findById(s.getWarehouseId()).orElse(null);
                current.setCompany(s.getSenderName());
                current.setPlace(pp != null ? pp.getCode() : null);
                current.setAddress(s.getPickupAddress());
                current.setWarehouseId(s.getWarehouseId());
                current.setWindowFrom(pp != null ? TimeSupport.hhmmOfMinutes(pp.getWindowFrom().toSecondOfDay() / 60) : "07:00");
                current.setWindowTo(pp != null ? TimeSupport.hhmmOfMinutes(pp.getWindowTo().toSecondOfDay() / 60) : "16:00");
            } else {
                current.setCompany(s.getReceiverName());
                current.setPlace(s.getDropoffCity().isBlank() ? null : s.getDropoffCity());
                current.setAddress(s.getDropoffAddress());
                current.setWindowFrom(TimeSupport.hhmm(s.getWindowFrom()));
                current.setWindowTo(TimeSupport.hhmm(s.getWindowTo()));
            }
            double begin = Math.max(a.arrivalS(), TimeSupport.minutes(current.getWindowFrom()) * 60.0);
            current.setEta(TimeSupport.hhmm(begin));
            result.add(current);
            prevLoc = a.location();
        }
        return result;
    }

    private static void narrowWindow(TripStopEn stop, ShipmentEn s, StopKind kind) {
        if (kind != StopKind.DELIVERY) {
            return;
        }
        String from = TimeSupport.hhmm(s.getWindowFrom());
        String to = TimeSupport.hhmm(s.getWindowTo());
        if (from.compareTo(stop.getWindowFrom()) > 0) {
            stop.setWindowFrom(from);
        }
        if (to.compareTo(stop.getWindowTo()) < 0) {
            stop.setWindowTo(to);
        }
    }
}
