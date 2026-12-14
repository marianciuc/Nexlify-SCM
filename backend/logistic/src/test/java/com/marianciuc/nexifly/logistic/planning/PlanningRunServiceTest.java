package com.marianciuc.nexifly.logistic.planning;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;

import com.marianciuc.nexifly.logistic.carrier.FleetAudit;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.money.Money;
import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.DirectDeliveryEvents;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.Enums.RunStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.RunTrigger;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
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
import com.marianciuc.nexifly.logistic.trip.ConstraintViolationException;
import com.marianciuc.nexifly.logistic.trip.TripEditing;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Route planner use cases (SCR-402…406, DLG-401…405): run lifecycle, approval economics, trips. */
class PlanningRunServiceTest {

    private static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final CarrierScope SCOPE = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);
    private static final LocalDate DATE = LocalDate.of(2026, 11, 27);
    private static final Instant NOW = Instant.parse("2026-11-26T14:05:00Z");

    private final PlanningRunRepository runs = mock(PlanningRunRepository.class);
    private final PlanningParamsRepository paramsRepo = mock(PlanningParamsRepository.class);
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final TripRepository trips = mock(TripRepository.class);
    private final TripStopRepository stops = mock(TripStopRepository.class);
    private final VehicleRepository vehicles = mock(VehicleRepository.class);
    private final VehicleTypeRepository types = mock(VehicleTypeRepository.class);
    private final DriverRepository drivers = mock(DriverRepository.class);
    private final DepotRepository depots = mock(DepotRepository.class);
    private final PlanningRunWorker worker = mock(PlanningRunWorker.class);
    private final TripEditing editing = mock(TripEditing.class);
    private final DockService docks = mock(DockService.class);
    private final DocumentService documents = mock(DocumentService.class);
    private final LogisticsEventPublisher events = mock(LogisticsEventPublisher.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final Json json = new Json(JsonMapper.builder().build());
    private final MutableClock clock = new MutableClock(NOW);
    private final List<Runnable> executed = new ArrayList<>();
    private final Executor executor = executed::add;
    private final VehicleTypeEn van = TestTypes.van();
    private final VehicleTypeEn truck = TestTypes.truck();

    private PlanningRunService service(boolean schedulerEnabled) {
        LogisticsProperties props = new LogisticsProperties(CARRIER, null,
                new LogisticsProperties.Planning("15:30", null, 45, 0, 0, null, 0, 0, schedulerEnabled), null, null,
                null);
        PlanningViews views = new PlanningViews(trips, stops, shipments, types, vehicles, depots, json);
        PlanningRunService created = new PlanningRunService(runs, paramsRepo, shipments, trips, stops, vehicles, types,
                drivers, worker, views, editing, docks, documents, events, props, executor, jdbc, json, clock);
        created.setAudit(mock(FleetAudit.class));
        created.setDepots(depots);
        created.setTransactions(org.springframework.transaction.support.TransactionOperations.withoutTransaction());
        return created;
    }

    private PlanningRunService service;

    @BeforeEach
    void setUp() {
        service = service(false);
        van.setCo2PerKm(0.25);
        van.setLdm(4.0);
        truck.setCo2PerKm(0.6);
        truck.setLdm(7.2);
        when(types.findById(van.getCode())).thenReturn(Optional.of(van));
        when(types.findById(truck.getCode())).thenReturn(Optional.of(truck));
        when(types.findAll()).thenReturn(List.of(van, truck));
    }

    // ------------------------------------------------------------------------------------------- fixtures

    private PlanningRunEn run(long id, RunStatus status) {
        PlanningRunEn r = new PlanningRunEn();
        r.setId(id);
        r.setCarrierCompanyId(CARRIER);
        r.setDeliveryDate(DATE);
        r.setStatus(status);
        r.setParams(json.write(new PlanningDtos.PlanningParams(30, "SZC1", List.of("VAN"), false)));
        r.setCreatedAt(NOW);
        r.setMatrixSource(MatrixSource.GRAPHHOPPER);
        when(runs.findById(id)).thenReturn(Optional.of(r));
        return r;
    }

    private TripEn trip(String number, Long runId, TripStatus status) {
        TripEn t = new TripEn();
        t.setId(UUID.randomUUID());
        t.setNumber(number);
        t.setCarrierCompanyId(CARRIER);
        t.setRunId(runId);
        t.setTripDate(DATE);
        t.setStatus(status);
        t.setPlate("ZS 1001A");
        t.setVehicleTypeCode(van.getCode());
        t.setVehicleDescription("Van");
        t.setDepotCode("SZC1");
        when(trips.findByCarrierCompanyIdAndNumber(CARRIER, number)).thenReturn(Optional.of(t));
        when(trips.findById(t.getId())).thenReturn(Optional.of(t));
        return t;
    }

    private ShipmentEn shipment(String number, ShipmentStatus status) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber(number);
        s.setOrderNumber("ORD-" + number.substring(number.length() - 4));
        s.setCarrierCompanyId(CARRIER);
        s.setSellerCompanyId(UUID.randomUUID());
        s.setSenderName("Sender");
        s.setReceiverName("Receiver");
        s.setPickupAddress("ul. Fabryczna 1, 72-010 Police");
        s.setDropoffCity("Gryfino");
        s.setWindowFrom(TimeSupport.at(DATE, "08:00"));
        s.setWindowTo(TimeSupport.at(DATE, "16:00"));
        s.setPoolDate(DATE);
        s.setWeightKg(400);
        s.setLdm(0.8);
        s.setHuCount(2);
        s.setStatus(status);
        when(shipments.findByCarrierCompanyIdAndNumber(CARRIER, number)).thenReturn(Optional.of(s));
        return s;
    }

    private TripStopEn stop(TripEn t, int seq, StopKind kind, String eta, ShipmentEn... onStop) {
        TripStopEn s = new TripStopEn();
        s.setId(UUID.randomUUID());
        s.setTripId(t.getId());
        s.setSeq(seq);
        s.setKind(kind);
        s.setCompany(kind == StopKind.PICKUP ? "Sender" : "Receiver " + seq);
        s.setEta(eta);
        s.setWindowFrom("08:00");
        s.setWindowTo("16:00");
        s.setPallets(2);
        s.setLegKm(10 * seq);
        s.setShipmentIds(json.write(java.util.Arrays.stream(onStop).map(x -> x.getId().toString()).toList()));
        return s;
    }

    private void stopsOf(TripEn t, List<TripStopEn> list, ShipmentEn... onTrip) {
        when(stops.findByTripIdOrderBySeq(t.getId())).thenReturn(list);
        when(stops.findByTripIdInOrderBySeq(any())).thenReturn(list);
        when(shipments.findByIdIn(any())).thenReturn(List.of(onTrip));
    }

    private static String code(Throwable e) {
        return ((DomainException) e).getCode();
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ------------------------------------------------------------------------------------------- queries

    @Nested
    class Queries {

        @Test
        @DisplayName("pool: READY_FOR_PLANNING shipments of the date with lane 'pickup city → drop-off city'")
        void pool() {
            ShipmentEn a = shipment("DST/2026/11/0001", ShipmentStatus.READY_FOR_PLANNING);
            ShipmentEn b = shipment("DST/2026/11/0002", ShipmentStatus.READY_FOR_PLANNING);
            b.setDropoffCity("");
            b.setPickupAddress("");
            when(shipments.findByCarrierCompanyIdAndStatusAndPoolDateOrderByNumber(CARRIER,
                    ShipmentStatus.READY_FOR_PLANNING, DATE)).thenReturn(List.of(a, b));

            List<PlanningDtos.PoolShipment> pool = service.pool(SCOPE, DATE);

            assertThat(pool).extracting(PlanningDtos.PoolShipment::lane)
                    .containsExactly("Police → Gryfino", "Sender → Receiver");
            assertThat(pool.get(0)).satisfies(p -> {
                assertThat(p.id()).isEqualTo(a.getId().toString());
                assertThat(p.date()).isEqualTo("2026-11-27");
                assertThat(p.poolDate()).isEqualTo("2026-11-27");
                assertThat(p.hu()).isEqualTo(2);
                assertThat(p.status()).isEqualTo("READY_FOR_PLANNING");
                assertThat(p.orderNumber()).isEqualTo("ORD-0001");
            });
        }

        @Test
        @DisplayName("run lookup: unknown, foreign-carrier and non-numeric ids are 404 NOT_FOUND")
        void runLookup() {
            PlanningRunEn own = run(5, RunStatus.PROPOSED);
            PlanningRunEn foreign = run(6, RunStatus.PROPOSED);
            foreign.setCarrierCompanyId(UUID.randomUUID());
            when(runs.findByCarrierCompanyIdOrderByIdDesc(CARRIER)).thenReturn(List.of(own));

            assertThat(service.run(SCOPE, "5").id()).isEqualTo("5");
            assertThat(service.runs(SCOPE)).extracting(PlanningDtos.PlanningRun::status).containsExactly("PROPOSED");
            assertThatThrownBy(() -> service.run(SCOPE, "6")).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
            assertThatThrownBy(() -> service.run(SCOPE, "7")).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
            assertThatThrownBy(() -> service.run(SCOPE, "abc")).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        }

        @Test
        @DisplayName("fleet: every vehicle and driver with the trip number it already has that day")
        void fleet() {
            VehicleEn busy = new VehicleEn();
            busy.setId(UUID.randomUUID());
            busy.setPlate("ZS 1001A");
            busy.setTypeCode(van.getCode());
            busy.setDescription("Ducato");
            VehicleEn free = new VehicleEn();
            free.setId(UUID.randomUUID());
            free.setPlate("ZS 2002T");
            free.setTypeCode(truck.getCode());
            DriverEn onTrip = new DriverEn();
            onTrip.setId(UUID.randomUUID());
            onTrip.setSlug("jan");
            onTrip.setName("Jan");
            DriverEn idle = new DriverEn();
            idle.setId(UUID.randomUUID());
            idle.setSlug("ola");
            idle.setName("Ola");
            TripEn t = trip("TR-0500", null, TripStatus.APPROVED);
            t.setVehicleId(busy.getId());
            t.setDriverId(onTrip.getId());
            when(trips.findByCarrierCompanyIdAndTripDateAndStatusIn(eq(CARRIER), eq(DATE), any())).thenReturn(List.of(t));
            when(vehicles.findByCarrierCompanyIdOrderByPlate(CARRIER)).thenReturn(List.of(busy, free));
            when(drivers.findByCarrierCompanyIdOrderByName(CARRIER)).thenReturn(List.of(onTrip, idle));

            PlanningDtos.PlanningFleet fleet = service.fleet(SCOPE, DATE);

            assertThat(fleet.vehicles()).extracting(PlanningDtos.FleetVehicleOption::plate,
                            PlanningDtos.FleetVehicleOption::type, PlanningDtos.FleetVehicleOption::busyTripId)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple("ZS 1001A", "VAN", "TR-0500"),
                            org.assertj.core.groups.Tuple.tuple("ZS 2002T", "TRUCK", null));
            assertThat(fleet.drivers()).extracting(PlanningDtos.DriverOption::name, PlanningDtos.DriverOption::busyTripId)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple("Jan", "TR-0500"),
                            org.assertj.core.groups.Tuple.tuple("Ola", null));
        }

        @Test
        @DisplayName("params: defaults until the carrier saves its own; run time from the configuration")
        void params() {
            assertThat(service.params(SCOPE)).isEqualTo(new PlanningDtos.PlanningParams(45, "SZC1+WAW1+POZ1+GDA1",
                    List.of("SEMI", "TRUCK", "VAN"), true));
            PlanningParamsEn stored = new PlanningParamsEn();
            stored.setCarrierCompanyId(CARRIER);
            stored.setTimeLimitS(20);
            stored.setDepot("WAW1");
            stored.setVehicleTypes("VAN,TRUCK");
            when(paramsRepo.findById(CARRIER)).thenReturn(Optional.of(stored));

            assertThat(service.params(SCOPE)).isEqualTo(new PlanningDtos.PlanningParams(20, "WAW1", List.of("VAN", "TRUCK"),
                    false));
            assertThat(service.runTime()).isEqualTo(LocalTime.of(15, 30));
        }

        @Test
        @DisplayName("saveParams: every depot code must be one of the carrier's depots → else 422 DEPOT_UNKNOWN")
        void saveParamsRejectsForeignDepots() {
            when(depots.findByCarrierCompanyIdOrderByCode(CARRIER)).thenReturn(List.of(depot("SZC1"), depot("WAW1")));

            assertThatThrownBy(() -> service.saveParams(SCOPE, new PlanningDtos.PlanningParams(25, "KRK",
                    List.of("VAN"), true))).satisfies(e -> assertThat(code(e)).isEqualTo("DEPOT_UNKNOWN"));
            assertThatThrownBy(() -> service.saveParams(SCOPE, new PlanningDtos.PlanningParams(25, "SZC1+KRK",
                    List.of("VAN"), true))).satisfies(e -> assertThat(code(e)).isEqualTo("DEPOT_UNKNOWN"));
            assertThatThrownBy(() -> service.saveParams(SCOPE, new PlanningDtos.PlanningParams(25, null,
                    List.of("VAN"), true))).satisfies(e -> assertThat(code(e)).isEqualTo("DEPOT_UNKNOWN"));
            verify(paramsRepo, never()).save(any());

            assertThat(service.saveParams(SCOPE, new PlanningDtos.PlanningParams(25, "SZC1+WAW1", List.of("VAN"), true))
                    .depot()).isEqualTo("SZC1+WAW1");
        }

        private DepotEn depot(String code) {
            DepotEn d = new DepotEn();
            d.setCarrierCompanyId(CARRIER);
            d.setCode(code);
            return d;
        }

        @Test
        @DisplayName("saveParams keeps only known vehicle classes; none → 422 VEHICLE_TYPES_REQUIRED")
        void saveParams() {
            when(depots.findByCarrierCompanyIdOrderByCode(CARRIER)).thenReturn(List.of(depot("SZC1")));
            PlanningDtos.PlanningParams saved = service.saveParams(SCOPE, new PlanningDtos.PlanningParams(25, "SZC1",
                    List.of("VAN", "BUS", "SEMI"), true));

            assertThat(saved).isEqualTo(new PlanningDtos.PlanningParams(25, "SZC1", List.of("VAN", "SEMI"), true));
            ArgumentCaptor<PlanningParamsEn> captor = ArgumentCaptor.forClass(PlanningParamsEn.class);
            verify(paramsRepo).save(captor.capture());
            assertThat(captor.getValue().getCarrierCompanyId()).isEqualTo(CARRIER);
            assertThat(captor.getValue().getVehicleTypes()).isEqualTo("VAN,SEMI");

            assertThatThrownBy(() -> service.saveParams(SCOPE, new PlanningDtos.PlanningParams(25, "SZC1", List.of("BUS"),
                    true))).satisfies(e -> assertThat(code(e)).isEqualTo("VEHICLE_TYPES_REQUIRED"));
            verify(paramsRepo, times(1)).save(any());
        }
    }

    // ------------------------------------------------------------------------------------------- run lifecycle

    @Nested
    class Start {

        @Test
        @DisplayName("an open run for the date → 409 PLANNING_RUN_EXISTS with its id")
        void openRunConflicts() {
            PlanningRunEn open = run(9, RunStatus.SOLVING);
            when(runs.findByCarrierCompanyIdAndDeliveryDateAndStatusIn(eq(CARRIER), eq(DATE), any()))
                    .thenReturn(List.of(open));

            assertThatThrownBy(() -> service.start(SCOPE, DATE, RunTrigger.MANUAL)).satisfies(e -> {
                assertThat(code(e)).isEqualTo("PLANNING_RUN_EXISTS");
                assertThat(((DomainException) e).getDetail()).isEqualTo("9");
            });
            verify(jdbc).queryForObject(anyString(), eq(Object.class), eq("planning-" + CARRIER));
            verify(runs, never()).save(any());
        }

        @Test
        @DisplayName("only backhaul transfers in the pool and backhauls off → 422 POOL_EMPTY")
        void emptyPool() {
            ShipmentEn transfer = shipment("DST/2026/11/0001", ShipmentStatus.READY_FOR_PLANNING);
            transfer.setKind(ShipmentKind.TRANSFER);
            PlanningParamsEn stored = new PlanningParamsEn();
            stored.setTimeLimitS(20);
            stored.setDepot("SZC1");
            stored.setVehicleTypes("VAN");
            stored.setIncludeBackhauls(false);
            when(paramsRepo.findById(CARRIER)).thenReturn(Optional.of(stored));
            when(shipments.findByCarrierCompanyIdAndStatusAndPoolDateOrderByNumber(CARRIER,
                    ShipmentStatus.READY_FOR_PLANNING, DATE)).thenReturn(List.of(transfer));

            assertThatThrownBy(() -> service.start(SCOPE, DATE, RunTrigger.MANUAL)).satisfies(e -> {
                assertThat(code(e)).isEqualTo("POOL_EMPTY");
                assertThat(((DomainException) e).getDetail()).isEqualTo("2026-11-27");
            });
        }

        @Test
        @DisplayName("QUEUED run with the params snapshot; the worker starts only after the commit")
        void startQueuesTheRun() {
            ShipmentEn order = shipment("DST/2026/11/0001", ShipmentStatus.READY_FOR_PLANNING);
            ShipmentEn transfer = shipment("DST/2026/11/0002", ShipmentStatus.READY_FOR_PLANNING);
            transfer.setKind(ShipmentKind.TRANSFER);
            when(shipments.findByCarrierCompanyIdAndStatusAndPoolDateOrderByNumber(CARRIER,
                    ShipmentStatus.READY_FOR_PLANNING, DATE)).thenReturn(List.of(order, transfer));
            when(runs.nextId()).thenReturn(1201L);
            TransactionSynchronizationManager.initSynchronization();

            PlanningDtos.PlanningRun view = service.start(SCOPE, DATE, RunTrigger.MANUAL);

            ArgumentCaptor<PlanningRunEn> captor = ArgumentCaptor.forClass(PlanningRunEn.class);
            verify(runs).save(captor.capture());
            PlanningRunEn saved = captor.getValue();
            assertThat(saved.getId()).isEqualTo(1201L);
            assertThat(saved.getStatus()).isEqualTo(RunStatus.QUEUED);
            assertThat(saved.getTrigger()).isEqualTo(RunTrigger.MANUAL);
            assertThat(saved.getShipmentsCount()).isEqualTo(2);            // default params include backhauls
            assertThat(saved.getProgress()).isZero();
            assertThat(saved.getCreatedAt()).isEqualTo(NOW);
            assertThat(json.read(saved.getParams(), PlanningDtos.PlanningParams.class).timeLimitS()).isEqualTo(45);
            assertThat(view.id()).isEqualTo("1201");
            assertThat(view.status()).isEqualTo("QUEUED");
            assertThat(view.progress()).isZero();

            assertThat(executed).isEmpty();
            List<TransactionSynchronization> sync = TransactionSynchronizationManager.getSynchronizations();
            assertThat(sync).hasSize(1);
            sync.get(0).afterCommit();
            assertThat(executed).hasSize(1);
            executed.get(0).run();
            verify(worker).execute(1201L);
        }

        @Test
        @DisplayName("a rejected executor marks the run FAILED instead of leaving it QUEUED")
        void rejectedExecutorFailsTheRun() {
            ShipmentEn order = shipment("DST/2026/11/0001", ShipmentStatus.READY_FOR_PLANNING);
            when(shipments.findByCarrierCompanyIdAndStatusAndPoolDateOrderByNumber(CARRIER,
                    ShipmentStatus.READY_FOR_PLANNING, DATE)).thenReturn(List.of(order));
            when(runs.nextId()).thenReturn(1301L);
            PlanningRunService full = service(false);
            ReflectionTestUtils.setField(full, "executor", (Executor) r -> {
                throw new java.util.concurrent.RejectedExecutionException("full");
            });
            TransactionSynchronizationManager.initSynchronization();

            full.start(SCOPE, DATE, RunTrigger.MANUAL);
            TransactionSynchronizationManager.getSynchronizations().get(0).afterCommit();

            verify(worker).markFailed(eq(1301L), anyString());
        }

        @Test
        @DisplayName("scheduled run: off by default; when on, plans the next workday and swallows business errors")
        void scheduledRun() {
            service.scheduledRun();
            verifyNoInteractions(jdbc);

            PlanningRunService enabled = service(true);
            clock.advance(java.time.Duration.ofDays(1));                  // Friday 27.11 → next workday Monday 30.11
            LocalDate monday = LocalDate.of(2026, 11, 30);
            when(shipments.findByCarrierCompanyIdAndStatusAndPoolDateOrderByNumber(CARRIER,
                    ShipmentStatus.READY_FOR_PLANNING, monday)).thenReturn(List.of());

            enabled.scheduledRun();                                        // POOL_EMPTY is logged, not thrown

            verify(runs).findByCarrierCompanyIdAndDeliveryDateAndStatusIn(eq(CARRIER), eq(monday), any());
            verify(runs, never()).save(any());
        }
    }

    @Nested
    class Approve {

        @Test
        @DisplayName("only a PROPOSED run can be approved or rejected → 409 PLANNING_RUN_NOT_PROPOSED")
        void notProposed() {
            run(3, RunStatus.SOLVING);

            assertThatThrownBy(() -> service.approve(SCOPE, "3"))
                    .satisfies(e -> assertThat(code(e)).isEqualTo("PLANNING_RUN_NOT_PROPOSED"));
            assertThatThrownBy(() -> service.reject(SCOPE, "3", "COST", null))
                    .satisfies(e -> assertThat(code(e)).isEqualTo("PLANNING_RUN_NOT_PROPOSED"));
        }

        @Test
        @DisplayName("DLG-403: trips APPROVED, shipments PLANNED with C_alloc summing to C_trip, docs, events, carry-over")
        @SuppressWarnings("unchecked")
        void approve() {
            PlanningRunEn r = run(4, RunStatus.PROPOSED);
            r.setSoloCost(new BigDecimal("900.00"));
            r.setPlanCost(new BigDecimal("600.00"));
            r.setPlanKm(120.5);
            r.setNaiveKm(200);
            r.setCo2Kg(30.1);
            r.setNaiveCo2Kg(50);
            r.setSolveMillis(1234L);
            ShipmentEn left = shipment("DST/2026/11/0009", ShipmentStatus.READY_FOR_PLANNING);
            left.setCarryOver(1);
            r.setUnassigned(json.write(List.of(new PlanningDtos.UnassignedShipment(left.getNumber(), "x", "y"),
                    new PlanningDtos.UnassignedShipment("DST/2026/11/9999", "gone", "y"))));
            TripEn t = trip("TR-0421", 4L, TripStatus.DRAFT);
            t.setPlannedCost(new BigDecimal("600.00"));
            t.setPlannedKm(120.5);
            t.setPeakWeightKg(550);
            t.setPeakLdm(2.0);
            TripEn dropped = trip("TR-0422", 4L, TripStatus.CANCELLED);
            when(trips.findByRunIdOrderByRouteSlot(4L)).thenReturn(List.of(t, dropped));
            ShipmentEn a = shipment("DST/2026/11/0001", ShipmentStatus.READY_FOR_PLANNING);
            a.setSoloCost(new BigDecimal("300.00"));
            ShipmentEn b = shipment("DST/2026/11/0002", ShipmentStatus.READY_FOR_PLANNING);
            b.setSoloCost(new BigDecimal("600.00"));
            b.setSellerCompanyId(a.getSellerCompanyId());
            List<TripStopEn> list = List.of(stop(t, 1, StopKind.PICKUP, "08:10", a, b),
                    stop(t, 2, StopKind.DELIVERY, "09:30", a), stop(t, 3, StopKind.DELIVERY, "10:45", b));
            stopsOf(t, list, a, b);

            PlanningDtos.ApproveResult result = service.approve(SCOPE, "4");

            assertThat(result).isEqualTo(new PlanningDtos.ApproveResult("4", 1));
            assertThat(r.getStatus()).isEqualTo(RunStatus.APPROVED);
            assertThat(r.getDecidedAt()).isEqualTo(NOW);
            assertThat(t.getStatus()).isEqualTo(TripStatus.APPROVED);
            assertThat(dropped.getStatus()).isEqualTo(TripStatus.CANCELLED);
            for (ShipmentEn s : List.of(a, b)) {
                assertThat(s.getStatus()).isEqualTo(ShipmentStatus.PLANNED);
                assertThat(s.getTripId()).isEqualTo(t.getId());
                assertThat(s.getPlanningRunId()).isEqualTo(4L);
                assertThat(s.getPickupEta()).isEqualTo(TimeSupport.at(DATE, "08:10"));
            }
            assertThat(a.getDeliveryEta()).isEqualTo(TimeSupport.at(DATE, "09:30"));
            assertThat(b.getDeliveryEta()).isEqualTo(TimeSupport.at(DATE, "10:45"));
            // C_alloc ∝ C_solo: 600 × 300/900 = 200, 600 × 600/900 = 400.
            assertThat(a.getAllocatedCost()).isEqualByComparingTo("200.00");
            assertThat(b.getAllocatedCost()).isEqualByComparingTo("400.00");
            assertThat(left.getCarryOver()).isEqualTo(2);                // back in the pool with priority

            verify(events, times(2)).shipmentEvent(eq("ShipmentPlanned"), any(), anyMap());
            verify(docks).createForTrip(eq(t), eq(list), anyMap());
            verify(documents).issue(t, DocumentKind.CMR, null, null, DocumentStatus.ISSUED);
            verify(documents).issue(t, DocumentKind.LOAD_PLAN, list.get(0), null, DocumentStatus.ISSUED);
            ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
            verify(events).publish(eq("PlanningRunCompleted"), eq("PlanningRun"),
                    eq(LogisticsEventPublisher.runAggregateId(4L)), payload.capture());
            Map<String, Object> p = payload.getValue();
            assertThat(p).containsEntry("planningRunId", "4").containsEntry("deliveryDate", "2026-11-27")
                    .containsEntry("shipments", 2).containsEntry("trips", 1).containsEntry("unassigned", 2)
                    .containsEntry("savingsPct", 0.3333).containsEntry("kmTotal", 120.5).containsEntry("kmSolo", 200.0)
                    .containsEntry("solveMillis", 1234L).containsEntry("matrixSource", "GRAPHHOPPER");
            assertThat(((Money) p.get("savings")).amount()).isEqualByComparingTo("300.00");
            List<Map<String, Object>> detail = (List<Map<String, Object>>) p.get("tripsDetail");
            assertThat(detail).singleElement().satisfies(d -> {
                assertThat(d).containsEntry("tripNumber", "TR-0421").containsEntry("vehicleType", "VAN_3_5T")
                        .containsEntry("shipments", 2).containsEntry("sellers", 1L).containsEntry("depotId", "SZC1");
                // empty running: first leg 10 km + (120.5 − 60 km of legs) back to the depot
                assertThat(d.get("emptyKm")).isEqualTo(70.5);
                assertThat((Map<String, Object>) d.get("peakFill")).containsEntry("weight", 0.5)
                        .containsEntry("floor", 0.5);
                assertThat(d.get("co2Kg")).isEqualTo(30.1);
            });
        }

        @Test
        @DisplayName("shipments without C_solo share the trip cost equally; a missing stop leaves the ETA empty")
        void approveWithoutSoloCosts() {
            run(8, RunStatus.PROPOSED);
            TripEn t = trip("TR-0431", 8L, TripStatus.DRAFT);
            t.setPlannedCost(new BigDecimal("100.01"));
            when(trips.findByRunIdOrderByRouteSlot(8L)).thenReturn(List.of(t));
            ShipmentEn a = shipment("DST/2026/11/0001", ShipmentStatus.READY_FOR_PLANNING);
            ShipmentEn b = shipment("DST/2026/11/0002", ShipmentStatus.READY_FOR_PLANNING);
            stopsOf(t, List.of(stop(t, 1, StopKind.PICKUP, "08:00", a, b), stop(t, 2, StopKind.DELIVERY, "09:00", a)),
                    a, b);

            service.approve(SCOPE, "8");

            assertThat(a.getAllocatedCost().add(b.getAllocatedCost())).isEqualByComparingTo("100.01");
            assertThat(b.getDeliveryEta()).isNull();
            assertThat(a.getDeliveryEta()).isNotNull();
        }

        @Test
        @DisplayName("DLG-402: REJECTED with reason/comment; DRAFT trips cancelled, shipments stay in the pool")
        void reject() {
            PlanningRunEn r = run(5, RunStatus.PROPOSED);
            TripEn draft = trip("TR-0441", 5L, TripStatus.DRAFT);
            TripEn approved = trip("TR-0442", 5L, TripStatus.APPROVED);
            when(trips.findByRunIdOrderByRouteSlot(5L)).thenReturn(List.of(draft, approved));

            PlanningDtos.PlanningRun view = service.reject(SCOPE, "5", "TOO_EXPENSIVE", "jutro");

            assertThat(r.getStatus()).isEqualTo(RunStatus.REJECTED);
            assertThat(r.getRejectReason()).isEqualTo("TOO_EXPENSIVE");
            assertThat(r.getRejectComment()).isEqualTo("jutro");
            assertThat(r.getDecidedAt()).isEqualTo(NOW);
            assertThat(draft.getStatus()).isEqualTo(TripStatus.CANCELLED);
            assertThat(approved.getStatus()).isEqualTo(TripStatus.APPROVED);
            assertThat(view.status()).isEqualTo("REJECTED");
            assertThat(view.rejectReason()).isEqualTo("TOO_EXPENSIVE");
            assertThat(view.progress()).isNull();
            verifyNoInteractions(events);
        }
    }

    // ------------------------------------------------------------------------------------------- trips

    @Nested
    class Trips {

        @Test
        @DisplayName("kursy: manual trips and trips of approved runs; cancelled drafts of rejected runs are hidden")
        void tripsList() {
            PlanningRunEn rejected = run(11, RunStatus.REJECTED);
            run(12, RunStatus.APPROVED);
            TripEn manual = trip("TR-0001", null, TripStatus.APPROVED);
            TripEn ofRejected = trip("TR-0002", rejected.getId(), TripStatus.CANCELLED);
            TripEn cancelledAfterApproval = trip("TR-0003", 12L, TripStatus.CANCELLED);
            TripEn running = trip("TR-0004", 12L, TripStatus.IN_PROGRESS);
            TripEn orphan = trip("TR-0005", 99L, TripStatus.CANCELLED);
            when(trips.findByCarrierCompanyIdAndStatusNotOrderByTripDateDescNumberAsc(CARRIER, TripStatus.DRAFT))
                    .thenReturn(List.of(manual, ofRejected, cancelledAfterApproval, running, orphan));

            assertThat(service.trips(SCOPE)).extracting(PlanningDtos.Trip::id)
                    .containsExactly("TR-0001", "TR-0003", "TR-0004", "TR-0005");
            assertThat(service.tripView(SCOPE, "TR-0004").runId()).isEqualTo("12");
        }

        @Test
        @DisplayName("a trip of another carrier is 404")
        void foreignTrip() {
            TripEn t = trip("TR-0009", null, TripStatus.APPROVED);
            t.setCarrierCompanyId(UUID.randomUUID());

            assertThatThrownBy(() -> service.trip(SCOPE, "TR-0009")).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
            assertThatThrownBy(() -> service.trip(SCOPE, "TR-9999")).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        }

        private VehicleEn vehicle(String plate) {
            VehicleEn v = new VehicleEn();
            v.setId(UUID.randomUUID());
            v.setCarrierCompanyId(CARRIER);
            v.setPlate(plate);
            v.setTypeCode(truck.getCode());
            v.setDescription("MAN TGL");
            when(vehicles.findByCarrierCompanyIdAndPlate(CARRIER, plate)).thenReturn(Optional.of(v));
            return v;
        }

        @Test
        @DisplayName("DLG-405: plate normalised, vehicle and driver (by name or slug) set on the trip")
        void assign() {
            TripEn t = trip("TR-0421", 4L, TripStatus.DRAFT);
            VehicleEn v = vehicle("ZS 2002T");
            DriverEn jan = new DriverEn();
            jan.setId(UUID.randomUUID());
            jan.setName("Jan Kowalski");
            jan.setSlug("jan-kowalski");
            when(drivers.findByCarrierCompanyIdOrderByName(CARRIER)).thenReturn(List.of(jan));
            // A DRAFT of another run with the same vehicle does not block (only one run gets approved).
            TripEn otherRunDraft = trip("TR-0300", 3L, TripStatus.DRAFT);
            otherRunDraft.setVehicleId(v.getId());
            when(trips.findByCarrierCompanyIdAndTripDateAndStatusIn(eq(CARRIER), eq(DATE), any()))
                    .thenReturn(List.of(t, otherRunDraft));

            PlanningDtos.AssignTripResult result = service.assign(SCOPE, "TR-0421",
                    new PlanningDtos.AssignTripRequest("4", "  jan KOWALSKI ", "  zs   2002t "));

            assertThat(result).isEqualTo(new PlanningDtos.AssignTripResult("TR-0421", "Jan Kowalski", "ZS 2002T"));
            assertThat(t.getVehicleId()).isEqualTo(v.getId());
            assertThat(t.getVehicleTypeCode()).isEqualTo(truck.getCode());
            assertThat(t.getVehicleDescription()).isEqualTo("MAN TGL");
            assertThat(t.getDriverId()).isEqualTo(jan.getId());

            service.assign(SCOPE, "TR-0421", new PlanningDtos.AssignTripRequest("4", "jan-kowalski", "ZS 2002T"));
            assertThat(t.getDriverName()).isEqualTo("Jan Kowalski");
            service.assign(SCOPE, "TR-0421", new PlanningDtos.AssignTripRequest("4", " ", "ZS 2002T"));
            assertThat(t.getDriverId()).isEqualTo(jan.getId());           // blank driver keeps the current one

            assertThatThrownBy(() -> service.assign(SCOPE, "TR-0421", new PlanningDtos.AssignTripRequest("4", "Nobody",
                    "ZS 2002T"))).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        }

        @Test
        @DisplayName("DLG-405: busy vehicle → 409 VEHICLE_ALREADY_ASSIGNED {plate, date, trip}; unknown plate 404")
        void assignConflicts() {
            TripEn t = trip("TR-0421", 4L, TripStatus.APPROVED);
            VehicleEn v = vehicle("ZS 2002T");
            TripEn clash = trip("TR-0300", 3L, TripStatus.APPROVED);
            clash.setVehicleId(v.getId());
            when(trips.findByCarrierCompanyIdAndTripDateAndStatusIn(eq(CARRIER), eq(DATE), any()))
                    .thenReturn(List.of(t, clash));

            assertThatThrownBy(() -> service.assign(SCOPE, "TR-0421", new PlanningDtos.AssignTripRequest(null, null,
                    "ZS 2002T"))).satisfies(e -> {
                assertThat(code(e)).isEqualTo("VEHICLE_ALREADY_ASSIGNED");
                assertThat(json.tree(((DomainException) e).getDetail()).path("trip").asString()).isEqualTo("TR-0300");
                assertThat(json.tree(((DomainException) e).getDetail()).path("date").asString()).isEqualTo("27.11");
                assertThat(json.tree(((DomainException) e).getDetail()).path("plate").asString()).isEqualTo("ZS 2002T");
            });

            VehicleEn foreign = vehicle("WA 0001X");
            foreign.setCarrierCompanyId(UUID.randomUUID());
            assertThatThrownBy(() -> service.assign(SCOPE, "TR-0421", new PlanningDtos.AssignTripRequest(null, null,
                    "WA 0001X"))).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));

            t.setStatus(TripStatus.IN_PROGRESS);
            assertThatThrownBy(() -> service.assign(SCOPE, "TR-0421", new PlanningDtos.AssignTripRequest(null, null,
                    "ZS 2002T"))).satisfies(e -> {
                assertThat(code(e)).isEqualTo("TRIP_NOT_ASSIGNABLE");
                assertThat(((DomainException) e).getDetail()).isEqualTo("IN_PROGRESS");
            });
        }

        @Test
        @DisplayName("same-run DRAFT clash also blocks the vehicle")
        void sameRunDraftClash() {
            TripEn t = trip("TR-0421", 4L, TripStatus.DRAFT);
            VehicleEn v = vehicle("ZS 2002T");
            TripEn sibling = trip("TR-0422", 4L, TripStatus.DRAFT);
            sibling.setVehicleId(v.getId());
            when(trips.findByCarrierCompanyIdAndTripDateAndStatusIn(eq(CARRIER), eq(DATE), any()))
                    .thenReturn(List.of(t, sibling));

            assertThatThrownBy(() -> service.assign(SCOPE, "TR-0421", new PlanningDtos.AssignTripRequest(null, null,
                    "ZS 2002T"))).satisfies(e -> assertThat(code(e)).isEqualTo("VEHICLE_ALREADY_ASSIGNED"));
        }

        @Test
        @DisplayName("DRW-401.02: moving a stop swaps it, renumbers, and Σ C_trip of the run follows the edit")
        void reorder() {
            PlanningRunEn r = run(4, RunStatus.PROPOSED);
            TripEn t = trip("TR-0421", 4L, TripStatus.DRAFT);
            t.setPlannedCost(new BigDecimal("500.00"));
            TripEn sibling = trip("TR-0422", 4L, TripStatus.DRAFT);
            sibling.setPlannedCost(new BigDecimal("250.00"));
            TripEn cancelled = trip("TR-0423", 4L, TripStatus.CANCELLED);
            cancelled.setPlannedCost(new BigDecimal("999.00"));
            when(trips.findByRunIdOrderByRouteSlot(4L)).thenReturn(List.of(t, sibling, cancelled));
            ShipmentEn a = shipment("DST/2026/11/0001", ShipmentStatus.READY_FOR_PLANNING);
            ShipmentEn b = shipment("DST/2026/11/0002", ShipmentStatus.READY_FOR_PLANNING);
            TripStopEn p = stop(t, 1, StopKind.PICKUP, "08:00", a, b);
            TripStopEn d1 = stop(t, 2, StopKind.DELIVERY, "09:00", a);
            TripStopEn d2 = stop(t, 3, StopKind.DELIVERY, "10:00", b);
            stopsOf(t, List.of(p, d1, d2), a, b);
            when(editing.retime(eq(t), any(), eq(true))).thenAnswer(inv -> {
                t.setPlannedCost(new BigDecimal("480.00"));               // retime re-prices the trip
                return Optional.empty();
            });

            PlanningDtos.PlanTrip view = service.reorder(SCOPE, "4", "TR-0421", 2, "up");

            assertThat(d2.getSeq()).isEqualTo(2);
            assertThat(d1.getSeq()).isEqualTo(3);
            assertThat(view.stops()).extracting(PlanningDtos.PlanStop::company)
                    .containsExactly("Sender", "Receiver 3", "Receiver 2");
            assertThat(r.getPlanCost()).isEqualByComparingTo("730.00");

            // Out of range: nothing moves and retime is not called again.
            service.reorder(SCOPE, "4", "TR-0421", 2, "down");
            service.reorder(SCOPE, "4", "TR-0421", 0, "up");
            verify(editing, times(1)).retime(any(), any(), anyBoolean());
        }

        @Test
        @DisplayName("DRW-401.02: a broken window → 422 CONSTRAINT_VIOLATION naming the moved and the displaced stop")
        void reorderViolation() {
            run(4, RunStatus.PROPOSED);
            TripEn t = trip("TR-0421", 4L, TripStatus.DRAFT);
            ShipmentEn a = shipment("DST/2026/11/0001", ShipmentStatus.READY_FOR_PLANNING);
            TripStopEn p = stop(t, 1, StopKind.PICKUP, "08:00", a);
            TripStopEn d = stop(t, 2, StopKind.DELIVERY, "09:00", a);
            stopsOf(t, List.of(p, d), a);
            when(editing.retime(eq(t), any(), eq(true))).thenReturn(Optional.of(new PlanningDtos.ConstraintViolation(
                    1, "Receiver 2", null, "Receiver 2", "07:40", "08:00", "16:00", 25)));

            assertThatThrownBy(() -> service.reorder(SCOPE, "4", "TR-0421", 0, "down"))
                    .isInstanceOfSatisfying(ConstraintViolationException.class, e -> {
                        assertThat(e.getViolation().position()).isEqualTo(1);
                        assertThat(e.getViolation().movedCompany()).isEqualTo("Receiver 2");
                        assertThat(e.getViolation().beforeCompany()).isEqualTo("Sender");
                        assertThat(e.getViolation().lateMin()).isEqualTo(25);
                    });
            assertThat(p.getSeq()).isEqualTo(1);                          // nothing persisted
        }

        @Test
        @DisplayName("reorder: a trip of another run is 404")
        void reorderForeignTrip() {
            run(4, RunStatus.PROPOSED);
            trip("TR-0421", 5L, TripStatus.DRAFT);

            assertThatThrownBy(() -> service.reorder(SCOPE, "4", "TR-0421", 1, "up"))
                    .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        }

        @Test
        @DisplayName("SCR-406.03: cancel returns PLANNED shipments to today's pool and cancels the dock slots")
        void cancel() {
            TripEn t = trip("TR-0421", 4L, TripStatus.APPROVED);
            ShipmentEn planned = shipment("DST/2026/11/0001", ShipmentStatus.PLANNED);
            planned.setTripId(t.getId());
            planned.setPoolDate(LocalDate.of(2026, 11, 20));
            planned.setPickupEta(NOW);
            ShipmentEn future = shipment("DST/2026/11/0002", ShipmentStatus.PLANNED);
            future.setPoolDate(LocalDate.of(2026, 12, 1));
            ShipmentEn delivered = shipment("DST/2026/11/0003", ShipmentStatus.DELIVERED);
            delivered.setTripId(t.getId());
            when(shipments.findByTripId(t.getId())).thenReturn(List.of(planned, future, delivered));

            PlanningDtos.Trip view = service.cancel(SCOPE, "TR-0421");

            assertThat(view.status()).isEqualTo("CANCELLED");
            assertThat(planned.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
            assertThat(planned.getTripId()).isNull();
            assertThat(planned.getPickupEta()).isNull();
            assertThat(planned.getPoolDate()).isEqualTo(LocalDate.of(2026, 11, 26));   // today (Warsaw)
            assertThat(future.getPoolDate()).isEqualTo(LocalDate.of(2026, 12, 1));
            assertThat(delivered.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
            assertThat(delivered.getTripId()).isEqualTo(t.getId());
            verify(docks).cancelForTrip(t.getId());

            TripEn done = trip("TR-0400", null, TripStatus.COMPLETED);
            assertThatThrownBy(() -> service.cancel(SCOPE, "TR-0400"))
                    .satisfies(e -> assertThat(code(e)).isEqualTo("TRIP_NOT_CANCELLABLE"));
            verify(docks, never()).cancelForTrip(done.getId());
            verify(docks, never()).createForTrip(any(), any(), anyMap());
            verify(documents, never()).issue(any(), any(), any(), isNull(), any());
        }

        @Test
        @DisplayName("WS-6 §5.11: a cancelled trip reports its DIRECT shipments back to the pool; ORDER ones stay silent")
        void cancelReportsDirectShipmentsBackToThePool() {
            DirectDeliveryEvents direct = mock(DirectDeliveryEvents.class);
            service.setDirectDeliveries(direct);
            TripEn t = trip("TR-0422", 4L, TripStatus.APPROVED);
            ShipmentEn sale = shipment("DW/2026/12/0001", ShipmentStatus.PLANNED);
            sale.setKind(ShipmentKind.DIRECT);
            sale.setTripId(t.getId());
            ShipmentEn order = shipment("DST/2026/12/0002", ShipmentStatus.PLANNED);
            order.setTripId(t.getId());
            when(shipments.findByTripId(t.getId())).thenReturn(List.of(sale, order));

            service.cancel(SCOPE, "TR-0422");

            verify(direct).returnedToPool(sale, t.getId());
            verify(direct, never()).returnedToPool(org.mockito.ArgumentMatchers.same(order), any());
            assertThat(sale.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
        }
    }
}
