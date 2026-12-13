package com.marianciuc.nexifly.logistic.planning;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executor;

import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.carrier.FleetAudit;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.DirectDeliveryEvents;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.RunStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.RunTrigger;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.VehicleStatus;
import com.marianciuc.nexifly.logistic.domain.PlanningParamsEn;
import com.marianciuc.nexifly.logistic.domain.PlanningRunEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PlanningParamsRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PlanningRunRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.ops.DockService;
import com.marianciuc.nexifly.logistic.ops.DocumentService;
import com.marianciuc.nexifly.logistic.tariff.TariffCalculator;
import com.marianciuc.nexifly.logistic.trip.ConstraintViolationException;
import com.marianciuc.nexifly.logistic.trip.TripEditing;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Route planner use cases (SCR-402…406, DLG-401…405, flow 45). */
@Service
public class PlanningRunService {

    private static final EnumSet<TripStatus> ACTIVE_TRIPS = EnumSet.of(TripStatus.DRAFT, TripStatus.APPROVED,
            TripStatus.IN_PROGRESS);

    private final PlanningRunRepository runs;
    private final PlanningParamsRepository paramsRepo;
    private final ShipmentRepository shipments;
    private final TripRepository trips;
    private final TripStopRepository stops;
    private final VehicleRepository vehicles;
    private final VehicleTypeRepository types;
    private final DriverRepository drivers;
    private final PlanningRunWorker worker;
    private final PlanningViews views;
    private final TripEditing editing;
    private final DockService docks;
    private final DocumentService documents;
    private final LogisticsEventPublisher events;
    private final LogisticsProperties props;
    private final Executor executor;
    private final JdbcTemplate jdbc;
    private final Json json;
    private final Clock clock;

    public PlanningRunService(PlanningRunRepository runs, PlanningParamsRepository paramsRepo,
                              ShipmentRepository shipments, TripRepository trips, TripStopRepository stops,
                              VehicleRepository vehicles, VehicleTypeRepository types, DriverRepository drivers,
                              PlanningRunWorker worker, PlanningViews views, TripEditing editing, DockService docks,
                              DocumentService documents, LogisticsEventPublisher events, LogisticsProperties props,
                              @Qualifier("planningExecutor") Executor executor, JdbcTemplate jdbc, Json json,
                              Clock clock) {
        this.runs = runs;
        this.paramsRepo = paramsRepo;
        this.shipments = shipments;
        this.trips = trips;
        this.stops = stops;
        this.vehicles = vehicles;
        this.types = types;
        this.drivers = drivers;
        this.worker = worker;
        this.views = views;
        this.editing = editing;
        this.docks = docks;
        this.documents = documents;
        this.events = events;
        this.props = props;
        this.executor = executor;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    private DepotRepository depots;

    /** Setter-injected: the constructor signature is recorded in the T-ARCH-01 freeze store. */
    @Autowired
    void setDepots(DepotRepository depots) {
        this.depots = depots;
    }

    private Executor partnerExecutor;

    /**
     * Partner runs solve on their own executor (threads = {@code partner.solverPermits}, own queue): the waiting ones
     * stay QUEUED in its queue without a thread, and platform runs never wait behind them. Setter-injected (frozen constructor).
     */
    @Autowired
    void setPartnerExecutor(@Qualifier("partnerPlanningExecutor") Executor partnerExecutor) {
        this.partnerExecutor = partnerExecutor;
    }

    private FleetAudit audit;

    /** Setter-injected for the same reason. */
    @Autowired
    void setAudit(FleetAudit audit) {
        this.audit = audit;
    }

    private static Map<String, Object> fields(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    private static String runLabel(PlanningRunEn run) {
        return "Run " + run.getId() + " · " + run.getDeliveryDate();
    }

    private TransactionOperations transactions;

    /** Setter-injected for the same reason. */
    @Autowired
    void setTransactions(TransactionOperations transactions) {
        this.transactions = transactions;
    }

    // ------------------------------------------------------------------------------------------- queries

    @Transactional(readOnly = true)
    public List<PlanningDtos.PoolShipment> pool(CarrierScope scope, LocalDate date) {
        return shipments.findByCarrierCompanyIdAndStatusAndPoolDateOrderByNumber(scope.carrierId(),
                        ShipmentStatus.READY_FOR_PLANNING, date).stream()
                .map(s -> new PlanningDtos.PoolShipment(s.getId().toString(), s.getNumber(), s.getSenderName(),
                        s.getReceiverName(), lane(s), s.getPoolDate().toString(),
                        s.getWindowFrom().atZone(TimeSupport.ZONE).toLocalDate().toString(),
                        s.getWindowFrom().toString(), s.getWindowTo().toString(), s.getHuCount(), s.getWeightKg(),
                        s.getLdm(), s.getStatus().name(),
                        s.getOrderNumber() != null ? s.getOrderNumber() : s.getSalesOrderNumber(),
                        s.getKind().name()))
                .toList();
    }

    static String lane(ShipmentEn s) {
        String from = com.marianciuc.nexifly.logistic.routing.Gazetteer.cityOf(s.getPickupAddress()).orElse(s.getSenderName());
        String to = s.getDropoffCity().isBlank() ? s.getReceiverName() : s.getDropoffCity();
        return from + " → " + to;
    }

    @Transactional(readOnly = true)
    public List<PlanningDtos.PlanningRun> runs(CarrierScope scope) {
        return runs.findByCarrierCompanyIdOrderByIdDesc(scope.carrierId()).stream().map(views::run).toList();
    }

    @Transactional(readOnly = true)
    public PlanningDtos.PlanningRun run(CarrierScope scope, String runId) {
        return views.run(find(scope, runId));
    }

    PlanningRunEn find(CarrierScope scope, String runId) {
        try {
            return runs.findById(Long.parseLong(runId)).filter(r -> scope.owns(r.getCarrierCompanyId()))
                    .orElseThrow(() -> LogisticsErrors.notFound("Planning run"));
        } catch (NumberFormatException e) {
            throw LogisticsErrors.notFound("Planning run");
        }
    }

    @Transactional(readOnly = true)
    public PlanningDtos.PlanningFleet fleet(CarrierScope scope, LocalDate date) {
        List<TripEn> dayTrips = trips.findByCarrierCompanyIdAndTripDateAndStatusIn(scope.carrierId(), date, ACTIVE_TRIPS);
        Map<String, VehicleTypeEn> typeByCode = new LinkedHashMap<>();
        types.findAll().forEach(t -> typeByCode.put(t.getCode(), t));
        List<PlanningDtos.FleetVehicleOption> v = vehicles.findByCarrierCompanyIdOrderByPlate(scope.carrierId()).stream()
                .filter(x -> x.getStatus() != VehicleStatus.RETIRED)
                .map(x -> new PlanningDtos.FleetVehicleOption(x.getPlate(), typeByCode.get(x.getTypeCode()).getPlanClass(),
                        x.getDescription(), dayTrips.stream().filter(t -> x.getId().equals(t.getVehicleId()))
                        .map(TripEn::getNumber).findFirst().orElse(null)))
                .toList();
        List<PlanningDtos.DriverOption> d = drivers.findByCarrierCompanyIdOrderByName(scope.carrierId()).stream()
                .filter(x -> x.getStatus() != DriverStatus.INACTIVE)
                .map(x -> new PlanningDtos.DriverOption(x.getSlug(), x.getName(), dayTrips.stream()
                        .filter(t -> x.getId().equals(t.getDriverId())).map(TripEn::getNumber).findFirst().orElse(null)))
                .toList();
        return new PlanningDtos.PlanningFleet(v, d);
    }

    /**
     * Stored params; a partner without a row gets its defaults stored on first read (§5.14): its first depot by code,
     * the classes of its non-retired vehicles, the partner solver limit. The platform keeps its in-code default.
     */
    @Transactional
    public PlanningDtos.PlanningParams params(CarrierScope scope) {
        PlanningParamsEn stored = paramsRepo.findById(scope.carrierId()).orElse(null);
        if (stored != null) {
            return toDto(stored);
        }
        if (scope.isPlatform()) {
            return new PlanningDtos.PlanningParams(props.planning().timeLimitS(), "SZC1+WAW1+POZ1+GDA1",
                    List.of("SEMI", "TRUCK", "VAN"), true);
        }
        PlanningDtos.PlanningParams defaults = partnerDefaults(scope);
        PlanningParamsEn row = new PlanningParamsEn();
        row.setCarrierCompanyId(scope.carrierId());
        row.setTimeLimitS(defaults.timeLimitS());
        row.setDepot(defaults.depot());
        row.setVehicleTypes(String.join(",", defaults.vehicleTypes()));
        row.setIncludeBackhauls(defaults.includeBackhauls());
        // Two first reads at once: the loser's insert is a no-op and it returns the winner's row.
        jdbc.update("INSERT INTO planning_params (carrier_company_id, time_limit_s, depot, vehicle_types, include_backhauls) "
                + "VALUES (?, ?, ?, ?, ?) ON CONFLICT (carrier_company_id) DO NOTHING", row.getCarrierCompanyId(),
                row.getTimeLimitS(), row.getDepot(), row.getVehicleTypes(), row.isIncludeBackhauls());
        return paramsRepo.findById(scope.carrierId()).map(this::toDto).orElse(defaults);
    }

    private PlanningDtos.PlanningParams partnerDefaults(CarrierScope scope) {
        String depot = depots.findByCarrierCompanyIdOrderByCode(scope.carrierId()).stream().map(DepotEn::getCode)
                .findFirst().orElseThrow(() -> LogisticsErrors.unprocessable("DEPOT_UNKNOWN", "Add a depot first"));
        Map<String, String> classOfType = new LinkedHashMap<>();
        types.findAll().forEach(t -> classOfType.put(t.getCode(), t.getPlanClass()));
        java.util.Set<String> used = new java.util.HashSet<>();
        vehicles.findByCarrierCompanyIdOrderByPlate(scope.carrierId()).stream()
                .filter(v -> v.getStatus() != VehicleStatus.RETIRED)
                .map(v -> classOfType.get(v.getTypeCode())).filter(Objects::nonNull).forEach(used::add);
        List<String> classes = List.of("SEMI", "TRUCK", "VAN").stream().filter(used::contains).toList();
        if (classes.isEmpty()) {
            throw LogisticsErrors.unprocessable("VEHICLE_TYPES_REQUIRED", "Add a vehicle first");
        }
        return new PlanningDtos.PlanningParams(props.partner().timeLimitS(), depot, classes, true);
    }

    private static Map<String, Object> paramFields(PlanningDtos.PlanningParams p) {
        return fields("timeLimitS", p.timeLimitS(), "depot", p.depot(), "vehicleTypes", p.vehicleTypes(),
                "includeBackhauls", p.includeBackhauls());
    }

    private PlanningDtos.PlanningParams toDto(PlanningParamsEn p) {
        return new PlanningDtos.PlanningParams(p.getTimeLimitS(), p.getDepot(),
                List.of(p.getVehicleTypes().split(",")), p.isIncludeBackhauls());
    }

    @Transactional
    public PlanningDtos.PlanningParams saveParams(CarrierScope scope, PlanningDtos.PlanningParams input) {
        List<String> classes = input.vehicleTypes().stream().filter(c -> List.of("SEMI", "TRUCK", "VAN").contains(c)).toList();
        if (classes.isEmpty()) {
            throw LogisticsErrors.unprocessable("VEHICLE_TYPES_REQUIRED", "Select at least one vehicle class");
        }
        requireOwnDepots(scope, input.depot());
        PlanningParamsEn stored = paramsRepo.findById(scope.carrierId()).orElse(null);
        PlanningDtos.PlanningParams was = stored != null ? toDto(stored) : scope.isPlatform()
                ? new PlanningDtos.PlanningParams(props.planning().timeLimitS(), "SZC1+WAW1+POZ1+GDA1",
                        List.of("SEMI", "TRUCK", "VAN"), true) : null;
        PlanningParamsEn p = stored != null ? stored : new PlanningParamsEn();
        p.setCarrierCompanyId(scope.carrierId());
        p.setTimeLimitS(input.timeLimitS());
        p.setDepot(input.depot());
        p.setVehicleTypes(String.join(",", classes));
        p.setIncludeBackhauls(input.includeBackhauls());
        paramsRepo.save(p);
        PlanningDtos.PlanningParams saved = toDto(p);
        audit.recordChanges(scope, "PARAMS_UPDATED", "PARAMS", "planning", "Planning parameters",
                was == null ? null : paramFields(was), paramFields(saved));
        return saved;
    }

    // ------------------------------------------------------------------------------------------- run lifecycle

    /** "Uruchom planowanie": 409 PLANNING_RUN_EXISTS when the date has an open run, 422 POOL_EMPTY. */
    @Transactional
    public PlanningDtos.PlanningRun start(CarrierScope scope, LocalDate date, RunTrigger trigger) {
        // Serialise starts per carrier (two clicks / scheduler and dispatcher at once).
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtext(?))", Object.class, "planning-" + scope.carrierId());
        if (!scope.isPlatform()) {
            requireNotTooSoon(scope);
        }
        List<PlanningRunEn> open = runs.findByCarrierCompanyIdAndDeliveryDateAndStatusIn(scope.carrierId(), date,
                EnumSet.of(RunStatus.QUEUED, RunStatus.MATRIX, RunStatus.SOLVING, RunStatus.PROPOSED));
        if (!open.isEmpty()) {
            throw LogisticsErrors.conflict("PLANNING_RUN_EXISTS", String.valueOf(open.get(0).getId()));
        }
        PlanningDtos.PlanningParams params = params(scope);
        long poolSize = shipments.findByCarrierCompanyIdAndStatusAndPoolDateOrderByNumber(scope.carrierId(),
                        ShipmentStatus.READY_FOR_PLANNING, date).stream()
                .filter(s -> s.getKind() != ShipmentKind.TRANSFER || params.includeBackhauls()).count();
        if (poolSize == 0) {
            throw LogisticsErrors.unprocessable("POOL_EMPTY", date.toString());
        }
        if (!scope.isPlatform() && poolSize > props.partner().maxPool()) {
            throw LogisticsErrors.unprocessable("PLANNING_POOL_TOO_LARGE", date.toString())
                    .withProperty("poolSize", poolSize).withProperty("max", props.partner().maxPool());
        }
        PlanningRunEn run = new PlanningRunEn();
        run.setId(runs.nextId());
        run.setCarrierCompanyId(scope.carrierId());
        run.setRequestedById(scope.actorId());
        run.setRequestedByEmail(scope.actorEmail());
        run.setDeliveryDate(date);
        run.setStatus(RunStatus.QUEUED);
        run.setTrigger(trigger);
        run.setParams(json.write(params));
        run.setShipmentsCount((int) poolSize);
        run.setProgress(0);
        run.setCreatedAt(clock.instant());
        runs.save(run);
        audit.record(scope, "RUN_REQUESTED", "RUN", String.valueOf(run.getId()), runLabel(run), null,
                fields("deliveryDate", date.toString(), "trigger", trigger.name(), "shipments", (int) poolSize));
        long id = run.getId();
        Executor target = scope.isPlatform() || partnerExecutor == null ? executor : partnerExecutor;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    target.execute(() -> worker.execute(id));
                } catch (java.util.concurrent.RejectedExecutionException e) {
                    // A full queue must not leave the run QUEUED forever (it would block its date).
                    worker.markFailed(id, "Planning queue is full, try again later");
                }
            }
        });
        return views.run(run);
    }

    /** Partner: one run per {@code minRunInterval}, counted from the last request of the carrier (409 with the next time). */
    private void requireNotTooSoon(CarrierScope scope) {
        runs.findFirstByCarrierCompanyIdOrderByIdDesc(scope.carrierId()).ifPresent(last -> {
            Instant next = last.getCreatedAt().plus(props.partner().minRunInterval());
            if (next.isAfter(clock.instant())) {
                throw LogisticsErrors.conflict("PLANNING_RUN_TOO_SOON", "Next planning run is allowed later")
                        .withProperty("nextAllowedAt", DateTimeFormatter.ISO_OFFSET_DATE_TIME
                                .format(next.atZone(TimeSupport.ZONE)));
            }
        });
    }

    /** Daily run of the platform carrier after the cut-off (flow 45; partners plan by hand), off by default ({@code logistics.planning.scheduler-enabled}). */
    @Scheduled(cron = "0 0 15 * * MON-FRI", zone = "Europe/Warsaw")
    @SchedulerLock(name = "logistic-scheduled-planning-run", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void scheduledRun() {
        if (!props.planning().schedulerEnabled()) {
            return;
        }
        try {
            // start() is called on this, past the proxy: without a transaction the worker would never be handed the run.
            transactions.executeWithoutResult(tx -> start(CarrierScope.platformSystem(props),
                    TimeSupport.nextWorkday(TimeSupport.today(clock)), RunTrigger.SCHEDULED));
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).info("Scheduled planning run skipped: {}", e.getMessage());
        }
    }

    /** DLG-403: run → APPROVED, trips APPROVED, shipments PLANNED, dock slots + documents, events. */
    @Transactional
    public PlanningDtos.ApproveResult approve(CarrierScope scope, String runId) {
        PlanningRunEn run = find(scope, runId);
        PlanningDtos.ApproveResult result = approve(String.valueOf(run.getId()));
        run.setDecidedByEmail(scope.actorEmail());
        audit.record(scope, "RUN_APPROVED", "RUN", String.valueOf(run.getId()), runLabel(run),
                fields("status", RunStatus.PROPOSED.name()), fields("status", RunStatus.APPROVED.name()));
        return result;
    }

    /** The run is checked by the caller; signature recorded in the T-ARCH-01 freeze store. */
    private PlanningDtos.ApproveResult approve(String runId) {
        PlanningRunEn run = runs.findById(Long.parseLong(runId)).orElseThrow();
        // Dock slots are booked at the platform's loading docks only.
        boolean platform = CarrierScope.ofCarrier(run.getCarrierCompanyId(), props).isPlatform();
        run.requireProposed();
        Instant now = clock.instant();
        run.setStatus(RunStatus.APPROVED);
        run.setDecidedAt(now);
        List<TripEn> runTrips = trips.findByRunIdOrderByRouteSlot(run.getId()).stream()
                .filter(t -> t.getStatus() == TripStatus.DRAFT).toList();
        List<Map<String, Object>> tripsDetail = new ArrayList<>();
        int planned = 0;
        for (TripEn trip : runTrips) {
            trip.transitionTo(TripStatus.APPROVED);
            List<TripStopEn> tripStops = stops.findByTripIdOrderBySeq(trip.getId());
            Map<String, ShipmentEn> byId = views.shipmentsOf(tripStops);
            List<ShipmentEn> onTrip = new ArrayList<>(byId.values());
            List<BigDecimal> alloc = TariffCalculator.allocate(trip.getPlannedCost(),
                    onTrip.stream().map(s -> s.getSoloCost() == null ? BigDecimal.ONE : s.getSoloCost()).toList());
            for (int i = 0; i < onTrip.size(); i++) {
                ShipmentEn s = onTrip.get(i);
                TripStopEn pickup = stopOf(tripStops, s, StopKind.PICKUP);
                TripStopEn delivery = stopOf(tripStops, s, StopKind.DELIVERY);
                s.transitionTo(ShipmentStatus.PLANNED, now);
                s.setTripId(trip.getId());
                s.setPlanningRunId(run.getId());
                s.setAllocatedCost(alloc.get(i));
                s.setPickupEta(pickup == null ? null : TimeSupport.at(trip.getTripDate(), pickup.getEta()));
                s.setDeliveryEta(delivery == null ? null : TimeSupport.at(trip.getTripDate(), delivery.getEta()));
                Map<String, Object> extra = new LinkedHashMap<>();
                extra.put("tripId", trip.getId());
                extra.put("tripNumber", trip.getNumber());
                extra.put("planningRunId", String.valueOf(run.getId()));
                extra.put("deliveryDate", trip.getTripDate().toString());
                extra.put("pickupEta", s.getPickupEta());
                extra.put("deliveryEta", s.getDeliveryEta());
                extra.put("allocatedCostNet", LogisticsEventPublisher.money(alloc.get(i)));
                extra.put("soloCostNet", LogisticsEventPublisher.money(s.getSoloCost()));
                events.shipmentEvent("ShipmentPlanned", s, extra);
                planned++;
            }
            if (platform) {
                docks.createForTrip(trip, tripStops, byId);
            }
            documents.issue(trip, DocumentKind.CMR, null, null, DocumentStatus.ISSUED);
            documents.issue(trip, DocumentKind.LOAD_PLAN, tripStops.isEmpty() ? null : tripStops.get(0), null,
                    DocumentStatus.ISSUED);
            VehicleTypeEn type = types.findById(trip.getVehicleTypeCode()).orElseThrow();
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("tripId", trip.getId());
            detail.put("tripNumber", trip.getNumber());
            detail.put("vehicleType", type.getCode());
            detail.put("depotId", trip.getDepotCode());
            detail.put("shipments", onTrip.size());
            detail.put("sellers", onTrip.stream().map(ShipmentEn::getSellerCompanyId).filter(Objects::nonNull).distinct().count());
            detail.put("plannedKm", trip.getPlannedKm());
            detail.put("emptyKm", emptyKm(trip, tripStops));
            detail.put("plannedCost", LogisticsEventPublisher.money(trip.getPlannedCost()));
            detail.put("peakFill", Map.of("weight", ratio(trip.getPeakWeightKg(), type.getPayloadKg()),
                    "floor", ratio(trip.getPeakLdm(), type.getLdm()), "volume", ratio(trip.getPeakLdm(), type.getLdm())));
            detail.put("co2Kg", Math.round(trip.getPlannedKm() * type.getCo2PerKm() * 10) / 10.0);
            tripsDetail.add(detail);
        }
        // Not planned: back in the pool with priority (vault 21 §6).
        PlanningDtos.PlanningRun view = views.run(run);
        List<String> unassignedNumbers = view.unassigned().stream().map(PlanningDtos.UnassignedShipment::number).toList();
        unassignedNumbers.forEach(n -> shipments.findByCarrierCompanyIdAndNumber(run.getCarrierCompanyId(), n)
                .ifPresent(s -> s.setCarryOver(s.getCarryOver() + 1)));

        BigDecimal savings = TariffCalculator.savings(run.getSoloCost(), run.getPlanCost());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("planningRunId", String.valueOf(run.getId()));
        payload.put("deliveryDate", run.getDeliveryDate().toString());
        payload.put("shipments", planned);
        payload.put("trips", runTrips.size());
        payload.put("unassigned", unassignedNumbers.size());
        payload.put("soloCostTotal", LogisticsEventPublisher.money(run.getSoloCost()));
        payload.put("planCostTotal", LogisticsEventPublisher.money(run.getPlanCost()));
        payload.put("savings", LogisticsEventPublisher.money(savings));
        payload.put("savingsPct", TariffCalculator.savingsShare(run.getSoloCost(), run.getPlanCost()));
        payload.put("kmTotal", run.getPlanKm());
        payload.put("kmSolo", run.getNaiveKm());
        payload.put("co2KgTotal", run.getCo2Kg());
        payload.put("co2KgSolo", run.getNaiveCo2Kg());
        payload.put("solveMillis", run.getSolveMillis());
        payload.put("matrixSource", run.getMatrixSource().name());
        payload.put("tripsDetail", tripsDetail);
        payload.put("carrierCompanyId", run.getCarrierCompanyId());
        events.publish("PlanningRunCompleted", "PlanningRun", LogisticsEventPublisher.runAggregateId(run.getId()), payload);
        return new PlanningDtos.ApproveResult(String.valueOf(run.getId()), runTrips.size());
    }

    private static double ratio(double value, double capacity) {
        return capacity <= 0 ? 0 : Math.round(value / capacity * 1000) / 1000.0;
    }

    /** Empty running: depot → first stop and last stop → depot. */
    public static double emptyKm(TripEn trip, List<TripStopEn> tripStops) {
        if (tripStops.isEmpty()) {
            return 0;
        }
        double legs = tripStops.stream().mapToDouble(TripStopEn::getLegKm).sum();
        double back = Math.max(0, trip.getPlannedKm() - legs);
        return Math.round((tripStops.get(0).getLegKm() + back) * 10) / 10.0;
    }

    private TripStopEn stopOf(List<TripStopEn> tripStops, ShipmentEn s, StopKind kind) {
        return tripStops.stream().filter(t -> t.getKind() == kind
                && json.strings(t.getShipmentIds()).contains(s.getId().toString())).findFirst().orElse(null);
    }

    /** DLG-402: run → REJECTED; the draft trips are dropped, shipments stay in the pool. */
    @Transactional
    public PlanningDtos.PlanningRun reject(CarrierScope scope, String runId, String reason, String comment) {
        PlanningRunEn run = find(scope, runId);
        run.requireProposed();
        run.setStatus(RunStatus.REJECTED);
        run.setRejectReason(reason);
        run.setRejectComment(comment);
        run.setDecidedAt(clock.instant());
        run.setDecidedByEmail(scope.actorEmail());
        trips.findByRunIdOrderByRouteSlot(run.getId()).stream()
                .filter(t -> t.getStatus() == TripStatus.DRAFT)
                .forEach(t -> t.setStatus(TripStatus.CANCELLED));
        audit.record(scope, "RUN_REJECTED", "RUN", String.valueOf(run.getId()), runLabel(run),
                fields("status", RunStatus.PROPOSED.name()),
                fields("status", RunStatus.REJECTED.name(), "rejectReason", reason, "rejectComment", comment));
        return views.run(run);
    }

    // ------------------------------------------------------------------------------------------- trips

    public TripEn trip(CarrierScope scope, String number) {
        return trips.findByCarrierCompanyIdAndNumber(scope.carrierId(), number)
                .filter(t -> scope.owns(t.getCarrierCompanyId()))
                .orElseThrow(() -> LogisticsErrors.notFound("Trip"));
    }

    @Transactional(readOnly = true)
    public List<PlanningDtos.Trip> trips(CarrierScope scope) {
        return views.trips(trips.findByCarrierCompanyIdAndStatusNotOrderByTripDateDescNumberAsc(scope.carrierId(),
                TripStatus.DRAFT).stream().filter(t -> t.getRunId() == null || isKurs(t)).toList());
    }

    /** Cancelled drafts of rejected runs are not kursy. */
    private boolean isKurs(TripEn t) {
        return t.getStatus() != TripStatus.CANCELLED || runs.findById(t.getRunId())
                .map(r -> r.getStatus() == RunStatus.APPROVED).orElse(true);
    }

    @Transactional(readOnly = true)
    public PlanningDtos.Trip tripView(CarrierScope scope, String number) {
        return views.trip(trip(scope, number));
    }

    /** DLG-405: 409 VEHICLE_ALREADY_ASSIGNED (detail JSON {plate, date, trip}) when the vehicle is busy that day. */
    @Transactional
    public PlanningDtos.AssignTripResult assign(CarrierScope scope, String tripNumber, PlanningDtos.AssignTripRequest input) {
        TripEn trip = trip(scope, tripNumber);
        if (trip.getStatus() != TripStatus.DRAFT && trip.getStatus() != TripStatus.APPROVED) {
            throw LogisticsErrors.conflict("TRIP_NOT_ASSIGNABLE", trip.getStatus().name());
        }
        String plate = input.plate().trim().toUpperCase().replaceAll("\\s+", " ");
        VehicleEn vehicle = vehicles.findByCarrierCompanyIdAndPlate(scope.carrierId(), plate)
                .filter(v -> scope.owns(v.getCarrierCompanyId()) && v.getStatus() != VehicleStatus.RETIRED)
                .orElseThrow(() -> LogisticsErrors.notFound("Vehicle"));
        trips.findByCarrierCompanyIdAndTripDateAndStatusIn(scope.carrierId(), trip.getTripDate(), ACTIVE_TRIPS).stream()
                .filter(t -> !t.getId().equals(trip.getId()) && vehicle.getId().equals(t.getVehicleId()))
                .filter(t -> t.getStatus() != TripStatus.DRAFT || Objects.equals(t.getRunId(), trip.getRunId()))
                .findFirst()
                .ifPresent(clash -> {
                    throw LogisticsErrors.conflict("VEHICLE_ALREADY_ASSIGNED", json.write(Map.of("plate", plate,
                            "date", TimeSupport.dayMonth(trip.getTripDate()), "trip", clash.getNumber())));
                });
        Map<String, Object> before = fields("plate", trip.getPlate(), "driver", trip.getDriverName());
        boolean crewed = trip.getDriverId() != null;
        trip.setVehicleId(vehicle.getId());
        trip.setPlate(vehicle.getPlate());
        trip.setVehicleTypeCode(vehicle.getTypeCode());
        trip.setVehicleDescription(vehicle.getDescription());
        if (input.driver() != null && !input.driver().isBlank()) {
            DriverEn driver = drivers.findByCarrierCompanyIdOrderByName(scope.carrierId()).stream()
                    .filter(d -> d.getName().equalsIgnoreCase(input.driver().trim()) || d.getSlug().equals(input.driver()))
                    .findFirst().orElseThrow(() -> LogisticsErrors.notFound("Driver"));
            if (driver.getStatus() == DriverStatus.INACTIVE) {
                // The account is deactivated or lost the driver role (users): not assignable until it is active again.
                throw LogisticsErrors.conflict("TRIP_NOT_ASSIGNABLE", "DRIVER_INACTIVE");
            }
            trip.setDriverId(driver.getId());
            trip.setDriverName(driver.getName());
        }
        audit.recordChanges(scope, crewed ? "TRIP_REASSIGNED" : "TRIP_ASSIGNED", "TRIP", trip.getNumber(),
                trip.getNumber(), before, fields("plate", trip.getPlate(), "driver", trip.getDriverName()));
        return new PlanningDtos.AssignTripResult(trip.getNumber(), trip.getDriverName(), trip.getPlate());
    }

    /** DRW-401.02: move a stop one place; 422 CONSTRAINT_VIOLATION when a window or the pickup order breaks. */
    @Transactional
    public PlanningDtos.PlanTrip reorder(CarrierScope scope, String runId, String tripNumber, int index,
                                         String direction) {
        PlanningRunEn run = find(scope, runId);
        run.requireProposed();
        TripEn trip = trip(scope, tripNumber);
        if (!Objects.equals(trip.getRunId(), run.getId())) {
            throw LogisticsErrors.notFound("Trip");
        }
        return reorder(String.valueOf(run.getId()), trip.getId().toString(), index, direction);
    }

    /** Run and trip are checked by the caller; signature recorded in the T-ARCH-01 freeze store. */
    private PlanningDtos.PlanTrip reorder(String runId, String tripId, int index, String direction) {
        PlanningRunEn run = runs.findById(Long.parseLong(runId)).orElseThrow();
        TripEn trip = trips.findById(UUID.fromString(tripId)).orElseThrow();
        List<TripStopEn> list = new ArrayList<>(stops.findByTripIdOrderBySeq(trip.getId()));
        int upper = "up".equalsIgnoreCase(direction) ? index - 1 : index;
        if (upper >= 0 && upper + 1 < list.size()) {
            TripStopEn later = list.get(upper);
            TripStopEn earlier = list.get(upper + 1);
            list.set(upper, earlier);
            list.set(upper + 1, later);
            var violation = editing.retime(trip, list, true);
            if (violation.isPresent()) {
                var v = violation.get();
                throw new ConstraintViolationException(new PlanningDtos.ConstraintViolation(v.position(),
                        v.company(), earlier.getCompany(), later.getCompany(), v.eta(), v.windowFrom(), v.windowTo(),
                        v.lateMin()));
            }
            for (int i = 0; i < list.size(); i++) {
                list.get(i).setSeq(i + 1);
            }
            // Σ C_trip of the run follows the edit (savings = Σ C_solo − Σ C_trip on the trips that get approved).
            run.setPlanCost(trips.findByRunIdOrderByRouteSlot(run.getId()).stream()
                    .filter(t -> t.getStatus() == TripStatus.DRAFT)
                    .map(t -> t.getId().equals(trip.getId()) ? trip.getPlannedCost() : t.getPlannedCost())
                    .reduce(BigDecimal.ZERO, BigDecimal::add));
        }
        return views.planTrip(trip, list, views.shipmentsOf(list));
    }

    /** SCR-406.03: DRAFT/APPROVED → CANCELLED; shipments return to the pool, dock slots are cancelled. */
    @Transactional
    public PlanningDtos.Trip cancel(CarrierScope scope, String tripNumber) {
        TripEn trip = trip(scope, tripNumber);
        TripStatus was = trip.getStatus();
        PlanningDtos.Trip result = cancel(trip.getId().toString());
        audit.record(scope, "TRIP_CANCELLED", "TRIP", trip.getNumber(), trip.getNumber(), fields("status", was.name()),
                fields("status", TripStatus.CANCELLED.name()));
        return result;
    }

    /** The trip is checked by the caller; signature recorded in the T-ARCH-01 freeze store. */
    private PlanningDtos.Trip cancel(String tripId) {
        TripEn trip = trips.findById(UUID.fromString(tripId)).orElseThrow();
        trip.transitionTo(TripStatus.CANCELLED);
        Instant now = clock.instant();
        for (ShipmentEn s : shipments.findByTripId(trip.getId())) {
            if (s.getStatus() == ShipmentStatus.PLANNED) {
                s.transitionTo(ShipmentStatus.READY_FOR_PLANNING, now);
                s.setTripId(null);
                s.setPickupEta(null);
                s.setDeliveryEta(null);
                LocalDate today = TimeSupport.today(clock);
                if (s.getPoolDate().isBefore(today)) {
                    s.setPoolDate(today);
                }
                reportReturnedToPool(s, trip.getId());
            }
        }
        docks.cancelForTrip(trip.getId());
        return views.trip(trip);
    }

    public LocalTime runTime() {
        return LocalTime.parse(props.planning().runTime());
    }

    private DirectDeliveryEvents directDeliveries;

    /** Setter-injected (frozen constructor); the direct-sale slice is reached through its domain interface. */
    @Autowired
    void setDirectDeliveries(DirectDeliveryEvents directDeliveries) {
        this.directDeliveries = directDeliveries;
    }

    /** WS-6 §5.11: the status of a direct sale flows back, so a DIRECT shipment returned to the pool is reported. */
    private void reportReturnedToPool(ShipmentEn s, UUID tripId) {
        if (s.getKind() == ShipmentKind.DIRECT && directDeliveries != null) {
            directDeliveries.returnedToPool(s, tripId);
        }
    }

    /**
     * Every code of {@code depot} ("SZC1" or "SZC1+WAW1") must be a depot of the caller's carrier: a foreign or unknown
     * one would leave the worker without a single vehicle (422 DEPOT_UNKNOWN).
     */
    private void requireOwnDepots(CarrierScope scope, String depot) {
        if (depot == null || depot.isBlank()) {
            throw LogisticsErrors.unprocessable("DEPOT_UNKNOWN", "Select a depot");
        }
        java.util.Set<String> own = new java.util.HashSet<>();
        depots.findByCarrierCompanyIdOrderByCode(scope.carrierId()).forEach(d -> own.add(d.getCode()));
        for (String code : depot.split("\\+")) {
            if (!own.contains(code.trim())) {
                throw LogisticsErrors.unprocessable("DEPOT_UNKNOWN", code.trim());
            }
        }
    }
}
