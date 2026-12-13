package com.marianciuc.nexifly.logistic.ops;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.Enums.Risk;
import com.marianciuc.nexifly.logistic.domain.Enums.RunStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.HandlingUnitEn;
import com.marianciuc.nexifly.logistic.domain.PlanningRunEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PlanningRunRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.tariff.TariffService;
import com.marianciuc.nexifly.logistic.trip.TripEditing;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Operations (SCR-401/404/407/414/415/418): pool, transfers, KPI report, live map, delivery risk and DLG-410. */
class OperationsServiceTest {

    /** Friday 2026-11-27, 09:00 Warsaw. */
    static final Instant NOW = Instant.parse("2026-11-27T08:00:00Z");
    static final LocalDate TODAY = LocalDate.of(2026, 11, 27);
    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final CarrierScope SCOPE = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);

    final Json json = new Json(JsonMapper.builder().build());
    final ShipmentRepository shipmentRepo = mock(ShipmentRepository.class);
    final HandlingUnitRepository units = mock(HandlingUnitRepository.class);
    final PlanningRunRepository runRepo = mock(PlanningRunRepository.class);
    final TripRepository tripRepo = mock(TripRepository.class);
    final TripStopRepository stopRepo = mock(TripStopRepository.class);
    final VehicleRepository vehicles = mock(VehicleRepository.class);
    final VehicleTypeRepository types = mock(VehicleTypeRepository.class);
    final TariffService tariff = mock(TariffService.class);
    final TripEditing editing = mock(TripEditing.class);
    final LogisticsEventPublisher events = mock(LogisticsEventPublisher.class);
    final MutableClock clock = new MutableClock(NOW);
    final List<PlanningRunEn> runs = new ArrayList<>();
    final List<TripEn> trips = new ArrayList<>();
    final List<ShipmentEn> shipments = new ArrayList<>();

    OperationsService service(boolean includeFallbackRuns) {
        return new OperationsService(shipmentRepo, units, runRepo, tripRepo, stopRepo, vehicles, types, tariff, editing,
                events, new LogisticsProperties(CARRIER, null, null, null, null, null), json, clock, includeFallbackRuns);
    }

    OperationsService service = service(false);

    @BeforeEach
    void setUp() {
        when(runRepo.findByCarrierCompanyIdAndStatusAndDeliveryDateBetweenOrderByDeliveryDate(eq(CARRIER),
                eq(RunStatus.APPROVED), any(), any())).thenAnswer(inv -> runs.stream()
                .filter(r -> !r.getDeliveryDate().isBefore(inv.getArgument(2)) && !r.getDeliveryDate().isAfter(inv.getArgument(3)))
                .toList());
        when(tripRepo.findByCarrierCompanyIdAndStatusAndTripDateBetween(eq(CARRIER), eq(TripStatus.COMPLETED), any(), any()))
                .thenAnswer(inv -> trips.stream().filter(t -> t.getStatus() == TripStatus.COMPLETED
                        && !t.getTripDate().isBefore(inv.getArgument(2)) && !t.getTripDate().isAfter(inv.getArgument(3))).toList());
        when(tripRepo.findById(any())).thenAnswer(inv ->
                trips.stream().filter(t -> t.getId().equals(inv.getArgument(0))).findFirst());
        when(shipmentRepo.findByCarrierCompanyIdAndStatusIn(eq(CARRIER), any())).thenAnswer(inv -> shipments);
        when(shipmentRepo.findById(any())).thenAnswer(inv ->
                shipments.stream().filter(s -> s.getId().equals(inv.getArgument(0))).findFirst());
        VehicleTypeEn van = TestTypes.van();
        van.setLdm(4.0);
        when(types.findAll()).thenReturn(List.of(van, TestTypes.truck()));
    }

    PlanningRunEn run(long id, LocalDate date, MatrixSource source, String solo, String plan, double naiveKm, double planKm) {
        PlanningRunEn r = new PlanningRunEn();
        r.setId(id);
        r.setDeliveryDate(date);
        r.setStatus(RunStatus.APPROVED);
        r.setMatrixSource(source);
        r.setSoloCost(new BigDecimal(solo));
        r.setPlanCost(new BigDecimal(plan));
        r.setNaiveKm(naiveKm);
        r.setPlanKm(planKm);
        r.setShipmentsCount(5);
        runs.add(r);
        return r;
    }

    TripEn trip(String number, LocalDate date, TripStatus status) {
        TripEn t = new TripEn();
        t.setId(UUID.randomUUID());
        t.setNumber(number);
        t.setTripDate(date);
        t.setStatus(status);
        t.setVehicleTypeCode("VAN_3_5T");
        t.setPlate("ZS " + number);
        trips.add(t);
        return t;
    }

    TripStopEn stop(TripEn t, int seq, StopKind kind, StopStatus status, String eta, String actual, String windowTo,
                    ShipmentEn... served) {
        TripStopEn s = new TripStopEn();
        s.setId(UUID.randomUUID());
        s.setTripId(t.getId());
        s.setSeq(seq);
        s.setKind(kind);
        s.setStatus(status);
        s.setEta(eta);
        s.setActual(actual);
        s.setWindowTo(windowTo);
        s.setLat(53 + seq / 10.0);
        s.setLng(14 + seq / 10.0);
        s.setLegKm(10);
        s.setShipmentIds(json.write(java.util.Arrays.stream(served).map(x -> x.getId().toString()).toList()));
        return s;
    }

    ShipmentEn shipment(String number, ShipmentStatus status) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber(number);
        s.setOrderId(UUID.randomUUID());
        s.setCarrierCompanyId(CARRIER);
        s.setStatus(status);
        s.setSenderName("Agro-Pol");
        s.setReceiverName("Bałtyk");
        s.setPoolDate(TODAY);
        s.setWindowFrom(NOW.plus(Duration.ofHours(4)));
        s.setWindowTo(NOW.plus(Duration.ofHours(8)));
        s.setUpdatedAt(NOW);
        shipments.add(s);
        return s;
    }

    static String code(Throwable e) {
        return ((DomainException) e).getCode();
    }

    // ------------------------------------------------------------------------------------------- pool / transfers

    @Test
    void poolListsOrderShipmentsWithTheirUnits() {
        ShipmentEn s = shipment("DST/1", ShipmentStatus.READY_FOR_PLANNING);
        s.setHuCount(1);
        s.setWeightKg(320);
        s.setRisk(Risk.MEDIUM);
        HandlingUnitEn hu = new HandlingUnitEn();
        hu.setSscc("359012340000000017");
        hu.setKind(HuKind.EUR);
        hu.setWeightKg(320);
        when(shipmentRepo.findByCarrierCompanyIdAndKindInAndStatusInOrderByPoolDateAscNumberAsc(eq(CARRIER),
                eq(EnumSet.of(ShipmentKind.ORDER, ShipmentKind.DIRECT)), any())).thenReturn(List.of(s));
        when(units.findByShipmentIdOrderBySeq(s.getId())).thenReturn(List.of(hu));

        List<OpsDtos.PoolListShipment> pool = service.poolList(SCOPE);

        assertThat(pool).hasSize(1);
        OpsDtos.PoolListShipment p = pool.getFirst();
        assertThat(p.number()).isEqualTo("DST/1");
        assertThat(p.poolDate()).isEqualTo("2026-11-27");
        assertThat(p.status()).isEqualTo("READY_FOR_PLANNING");
        assertThat(p.risk()).isEqualTo("MEDIUM");
        assertThat(p.units()).containsExactly(new OpsDtos.PoolHandlingUnit("359012340000000017", hu.kindLabel(), 320));
        assertThat(p.kind()).isEqualTo("ORDER");
    }

    @Test
    void transfersShowTheirTripStopsPriceAndMonthlyRevenue() {
        TripEn t = trip("TR-1", LocalDate.of(2026, 11, 26), TripStatus.APPROVED);
        TripEn old = trip("TR-0", LocalDate.of(2026, 10, 2), TripStatus.COMPLETED);
        ShipmentEn cancelled = transfer("TRF-0", ShipmentStatus.CANCELLED);
        ShipmentEn inserted = transfer("TRF-1", ShipmentStatus.PLANNED);
        inserted.setTripId(t.getId());
        inserted.setTransferPrice(new BigDecimal("300.00"));
        inserted.setOrderNumber("PRZ/7");
        ShipmentEn lastMonth = transfer("TRF-2", ShipmentStatus.PLANNED);
        lastMonth.setTripId(old.getId());
        lastMonth.setSoloCost(new BigDecimal("100.00"));
        ShipmentEn stuck = transfer("TRF-3", ShipmentStatus.READY_FOR_PLANNING);
        stuck.setCarryOver(2);
        stuck.setSoloCost(new BigDecimal("999.00"));
        ShipmentEn pooled = transfer("TRF-4", ShipmentStatus.READY_FOR_PLANNING);
        pooled.setSoloCost(new BigDecimal("200.00"));
        ShipmentEn unpriced = transfer("TRF-5", ShipmentStatus.READY_FOR_PLANNING);
        when(tariff.price(CARRIER, new BigDecimal("200.00"))).thenReturn(new BigDecimal("190.00"));
        when(tariff.price(CARRIER, new BigDecimal("100.00"))).thenReturn(new BigDecimal("95.00"));
        when(shipmentRepo.findByCarrierCompanyIdAndKindOrderByPoolDateDescNumberAsc(CARRIER, ShipmentKind.TRANSFER))
                .thenReturn(List.of(cancelled, inserted, lastMonth, stuck, pooled, unpriced));
        when(stopRepo.findByTripIdOrderBySeq(t.getId())).thenReturn(List.of(
                stop(t, 1, StopKind.PICKUP, StopStatus.PENDING, "08:00", null, "16:00", inserted),
                stop(t, 2, StopKind.DELIVERY, StopStatus.PENDING, "09:00", null, "16:00"),
                stop(t, 3, StopKind.DELIVERY, StopStatus.PENDING, "10:00", null, "16:00", inserted)));
        when(stopRepo.findByTripIdOrderBySeq(old.getId())).thenReturn(List.of());
        PlanningRunEn last = new PlanningRunEn();
        last.setId(1200L);
        when(runRepo.findByCarrierCompanyIdOrderByIdDesc(CARRIER)).thenReturn(List.of(last));

        OpsDtos.TransfersOverview o = service.transfers(SCOPE);

        assertThat(o.transfers()).extracting(OpsDtos.PoolTransfer::number)
                .containsExactly("PRZ/7", "TRF-2", "TRF-3", "TRF-4", "TRF-5");
        OpsDtos.PoolTransfer in = o.transfers().getFirst();
        assertThat(in.status()).isEqualTo("INSERTED");
        assertThat(in.tripId()).isEqualTo("TR-1");
        assertThat(in.stopFrom()).isEqualTo(1);
        assertThat(in.stopTo()).isEqualTo(3);
        assertThat(in.price()).isEqualTo(300.0);
        assertThat(o.transfers().get(1).price()).isEqualTo(95.0);
        assertThat(o.transfers().get(2).status()).isEqualTo("NOT_INSERTABLE");
        assertThat(o.transfers().get(2).price()).isNull();
        assertThat(o.transfers().get(3).status()).isEqualTo("IN_POOL");
        assertThat(o.transfers().get(3).price()).isEqualTo(190.0);
        assertThat(o.transfers().get(3).tripId()).isNull();
        assertThat(o.transfers().get(4).price()).isNull();
        assertThat(o.revenue()).as("only transfers on this month's trips").isEqualTo(300.0);
        assertThat(o.nextRun()).isEqualTo(new OpsDtos.NextRun(1201, "15:00"));

        when(runRepo.findByCarrierCompanyIdOrderByIdDesc(CARRIER)).thenReturn(List.of());
        assertThat(service.transfers(SCOPE).nextRun().number()).isEqualTo(1188);
    }

    ShipmentEn transfer(String number, ShipmentStatus status) {
        ShipmentEn s = shipment(number, status);
        s.setKind(ShipmentKind.TRANSFER);
        s.setHuCount(2);
        return s;
    }

    // ------------------------------------------------------------------------------------------- report

    @Test
    void reportComputesSavingsFillOtifAndSeriesFromGraphHopperRunsOnly() {
        PlanningRunEn nov = run(1201, LocalDate.of(2026, 11, 10), MatrixSource.GRAPHHOPPER, "1000.00", "800.00", 500, 400);
        run(1202, LocalDate.of(2026, 11, 20), MatrixSource.FALLBACK, "500.00", "450.00", 100, 90);
        run(1100, LocalDate.of(2026, 10, 5), MatrixSource.GRAPHHOPPER, "300.00", "270.00", 60, 50);
        TripEn c1 = trip("TR-10", LocalDate.of(2026, 11, 10), TripStatus.COMPLETED);
        c1.setPeakWeightKg(550);
        c1.setPeakLdm(2);
        c1.setPlannedKm(100);
        TripEn c2 = trip("TR-9", LocalDate.of(2026, 10, 5), TripStatus.COMPLETED);
        c2.setPeakWeightKg(1100);
        c2.setPlannedKm(50);
        TripEn cancelled = trip("TR-11", LocalDate.of(2026, 11, 10), TripStatus.CANCELLED);
        TripStopEn ok = stop(c1, 1, StopKind.DELIVERY, StopStatus.DELIVERED, "10:00", "11:00", "12:00");
        TripStopEn failed = stop(c1, 2, StopKind.DELIVERY, StopStatus.DELIVERY_FAILED, "13:00", "13:00", "14:00");
        TripStopEn picked = stop(c1, 3, StopKind.PICKUP, StopStatus.PICKED_UP, "07:00", "07:00", "16:00");
        when(stopRepo.findByTripIdOrderBySeq(c1.getId())).thenReturn(List.of(ok, failed, picked));
        TripStopEn late = stop(c2, 1, StopKind.DELIVERY, StopStatus.DELIVERED, "10:00", "15:00", "12:00");
        when(stopRepo.findByTripIdOrderBySeq(c2.getId())).thenReturn(List.of(late));
        when(tripRepo.findByRunIdOrderByRouteSlot(nov.getId())).thenReturn(List.of(c1, cancelled));
        when(shipmentRepo.findByTripId(c1.getId())).thenReturn(List.of(new ShipmentEn(), new ShipmentEn(),
                new ShipmentEn(), new ShipmentEn(), new ShipmentEn(), new ShipmentEn()));

        OpsDtos.LogisticsReport r = service.report(SCOPE, YearMonth.of(2026, 11));

        assertThat(r.month()).isEqualTo("2026-11");
        assertThat(r.to()).isEqualTo("2026-11-10");
        assertThat(r.runs()).as("FALLBACK run excluded (ADR-013)").isEqualTo(1);
        assertThat(r.trips()).isEqualTo(1);
        assertThat(r.savings()).isEqualTo(200.0);
        assertThat(r.savingsShare()).isEqualTo(0.2);
        assertThat(r.savedKm()).isEqualTo(100.0);
        assertThat(r.savedKmShare()).isEqualTo(0.2);
        assertThat(r.fill()).isEqualTo(0.5);
        assertThat(r.fillDeltaPp()).isEqualTo(-50.0);
        assertThat(r.ldmFill()).isEqualTo(0.5);
        assertThat(r.otif()).isEqualTo(0.5);
        assertThat(r.otifDeltaPp()).isEqualTo(50.0);
        assertThat(r.costSeries()).hasSize(6);
        assertThat(r.costSeries().getLast()).isEqualTo(new OpsDtos.CostPoint("2026-11", 800.0, 1000.0));
        assertThat(r.costSeries().get(4)).isEqualTo(new OpsDtos.CostPoint("2026-10", 270.0, 300.0));
        assertThat(r.costSeries().getFirst().month()).isEqualTo("2026-06");
        assertThat(r.emptySeries().getLast().current()).as("first leg + return of 100 km").isEqualTo(80.0);
        assertThat(r.emptySeries().getLast().previous()).isZero();
        assertThat(r.runsList()).containsExactly(new OpsDtos.ReportRun("1201", 1201, "2026-11-10", 1, 6, 800.0, 200.0));
    }

    @Test
    void reportOfAnEmptyMonthHasNoKpis() {
        OpsDtos.LogisticsReport r = service.report(SCOPE, YearMonth.of(2026, 5));
        assertThat(r.to()).isNull();
        assertThat(r.savings()).isNull();
        assertThat(r.savingsShare()).isNull();
        assertThat(r.savedKm()).isNull();
        assertThat(r.fill()).isNull();
        assertThat(r.fillDeltaPp()).isNull();
        assertThat(r.otif()).isNull();
        assertThat(r.otifDeltaPp()).isNull();
        assertThat(r.runsList()).isEmpty();
    }

    @Test
    void localStandCountsFallbackRunsAndDatesTheReportByTheRun() {
        service = service(true);
        run(1300, LocalDate.of(2026, 12, 3), MatrixSource.FALLBACK, "500.00", "400.00", 0, 0);
        when(tripRepo.findByRunIdOrderByRouteSlot(1300L)).thenReturn(List.of());

        OpsDtos.LogisticsReport r = service.report(SCOPE, YearMonth.of(2026, 12));

        assertThat(r.runs()).isEqualTo(1);
        assertThat(r.to()).isEqualTo("2026-12-03");
        assertThat(r.savings()).isEqualTo(100.0);
        assertThat(r.savedKm()).isZero();
        assertThat(r.savedKmShare()).as("no naive km").isNull();
        assertThat(r.runsList().getFirst().shipments()).isEqualTo(5);
    }

    // ------------------------------------------------------------------------------------------- live map

    @Test
    void liveMapPositionsVehiclesAndComputesTheDelay() {
        TripEn gps = trip("TR-20", TODAY, TripStatus.IN_PROGRESS);
        gps.setVehicleId(UUID.randomUUID());
        gps.setRouteSlot(2);
        gps.setPlannedKm(123.45);
        VehicleEn v = new VehicleEn();
        v.setLastLat(53.5);
        v.setLastLng(14.6);
        v.setLastSignalAt(NOW.minusSeconds(30));
        when(vehicles.findById(gps.getVehicleId())).thenReturn(Optional.of(v));
        TripStopEn done = stop(gps, 1, StopKind.PICKUP, StopStatus.PICKED_UP, "07:00", "07:05", "16:00");
        TripStopEn next = stop(gps, 2, StopKind.DELIVERY, StopStatus.PENDING, "08:30", null, "16:00");
        when(stopRepo.findByTripIdOrderBySeq(gps.getId())).thenReturn(List.of(done, next));

        TripEn noGps = trip("TR-21", TODAY, TripStatus.IN_PROGRESS);
        noGps.setStartedAt(NOW.minusSeconds(3600));
        TripStopEn closed = stop(noGps, 1, StopKind.DELIVERY, StopStatus.DELIVERED, "07:00", "07:00", "16:00");
        when(stopRepo.findByTripIdOrderBySeq(noGps.getId())).thenReturn(List.of(closed));

        TripEn fresh = trip("TR-22", TODAY, TripStatus.IN_PROGRESS);
        fresh.setVehicleId(UUID.randomUUID());
        when(stopRepo.findByTripIdOrderBySeq(fresh.getId())).thenReturn(List.of());

        TripEn notStarted = trip("TR-23", TODAY, TripStatus.IN_PROGRESS);
        TripStopEn waiting = stop(notStarted, 1, StopKind.PICKUP, StopStatus.PENDING, "12:00", null, "16:00");
        when(stopRepo.findByTripIdOrderBySeq(notStarted.getId())).thenReturn(List.of(waiting));

        when(tripRepo.findByCarrierCompanyIdAndStatusIn(eq(CARRIER), any())).thenReturn(List.of(gps, noGps, fresh, notStarted));

        List<OpsDtos.LiveVehicle> live = service.live(SCOPE);

        OpsDtos.LiveVehicle a = live.get(0);
        assertThat(a.lat()).isEqualTo(53.5);
        assertThat(a.lng()).isEqualTo(14.6);
        assertThat(a.stop()).isEqualTo(2);
        assertThat(a.stops()).isEqualTo(2);
        assertThat(a.delayMin()).as("planned 08:30, now 09:00").isEqualTo(30);
        assertThat(a.eta()).isEqualTo("09:00");
        assertThat(a.route()).isEqualTo(2);
        assertThat(a.km()).isEqualTo(123.5);
        assertThat(a.lastSignalAt()).isEqualTo(NOW.minusSeconds(30).toString());
        OpsDtos.LiveVehicle b = live.get(1);
        assertThat(b.lat()).as("last completed stop").isEqualTo(closed.getLat());
        assertThat(b.stop()).isEqualTo(1);
        assertThat(b.eta()).isEmpty();
        assertThat(b.delayMin()).isZero();
        assertThat(b.lastSignalAt()).isEqualTo(NOW.minusSeconds(3600).toString());
        OpsDtos.LiveVehicle c = live.get(2);
        assertThat(c.lat()).as("centre of Poland").isEqualTo(52.07);
        assertThat(c.lng()).isEqualTo(19.48);
        assertThat(c.lastSignalAt()).isEqualTo(NOW.toString());
        OpsDtos.LiveVehicle d = live.get(3);
        assertThat(d.lat()).as("first stop").isEqualTo(waiting.getLat());
        assertThat(d.delayMin()).isZero();
        assertThat(d.eta()).isEqualTo("12:00");
    }

    // ------------------------------------------------------------------------------------------- risk

    @Test
    void riskThresholds() {
        assertThat(OperationsService.riskOf(29)).isEqualTo(Risk.HIGH);
        assertThat(OperationsService.riskOf(30)).isEqualTo(Risk.MEDIUM);
        assertThat(OperationsService.riskOf(89)).isEqualTo(Risk.MEDIUM);
        assertThat(OperationsService.riskOf(90)).isEqualTo(Risk.LOW);
        assertThat(OperationsService.same("a", "a")).isTrue();
        assertThat(OperationsService.same(null, "a")).isFalse();
    }

    /** s2: not ready, 20 min slack; s3: delayed trip, 0 min; s4: already MEDIUM; s5: comfortable; s1 beyond horizon. */
    void riskWorld() {
        ShipmentEn s1 = shipment("S1", ShipmentStatus.READY_FOR_PLANNING);
        s1.setPoolDate(TODAY.plusDays(2));
        s1.setWindowTo(NOW);

        ShipmentEn s2 = shipment("S2", ShipmentStatus.AWAITING_READINESS);
        s2.setWindowFrom(NOW.plus(Duration.ofHours(1)));
        s2.setWindowTo(NOW.plus(Duration.ofMinutes(200)));

        TripEn running = trip("TR-30", TODAY, TripStatus.IN_PROGRESS);
        when(stopRepo.findByTripIdOrderBySeq(running.getId())).thenReturn(List.of(
                stop(running, 1, StopKind.PICKUP, StopStatus.PICKED_UP, "07:00", "07:00", "16:00"),
                stop(running, 2, StopKind.DELIVERY, StopStatus.PENDING, "08:00", null, "16:00")));
        ShipmentEn s3 = shipment("S3", ShipmentStatus.PICKED_UP);
        s3.setTripId(running.getId());
        s3.setDeliveryEta(NOW.plus(Duration.ofHours(1)));
        s3.setWindowFrom(NOW);
        s3.setWindowTo(NOW.plus(Duration.ofHours(2)));

        TripEn approved = trip("TR-31", TODAY.plusDays(1), TripStatus.APPROVED);
        ShipmentEn s4 = shipment("S4", ShipmentStatus.PLANNED);
        s4.setTripId(approved.getId());
        s4.setRisk(Risk.MEDIUM);
        s4.setDeliveryEta(NOW.plus(Duration.ofHours(1)));
        s4.setWindowFrom(NOW);
        s4.setWindowTo(NOW.plus(Duration.ofHours(2)));

        ShipmentEn s5 = shipment("S5", ShipmentStatus.READY_FOR_PLANNING);
        s5.setWindowTo(NOW.plus(Duration.ofHours(10)));
    }

    @Test
    void refreshPublishesEveryRiskChange() {
        riskWorld();

        service.refreshRisks();

        ShipmentEn s2 = shipments.get(1);
        ShipmentEn s3 = shipments.get(2);
        assertThat(s2.getRisk()).isEqualTo(Risk.HIGH);
        assertThat(s2.getRiskCause()).isEqualTo("Towar nie jest jeszcze gotowy do odbioru");
        assertThat(s3.getRisk()).isEqualTo(Risk.HIGH);
        assertThat(s3.getRiskCause()).isEqualTo("Opóźnienie kursu TR-30 o 60 min");
        assertThat(shipments.get(0).getRisk()).as("beyond the horizon").isEqualTo(Risk.LOW);
        assertThat(shipments.get(3).getRisk()).isEqualTo(Risk.MEDIUM);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> extra = ArgumentCaptor.forClass(Map.class);
        verify(events, times(2)).shipmentEvent(eq("DeliveryRiskChanged"), any(), extra.capture());
        assertThat(extra.getAllValues().get(0)).containsEntry("previousRisk", "LOW").containsEntry("risk", "HIGH")
                .containsEntry("slackMin", 20L).containsEntry("tripNumber", null);
        assertThat(extra.getAllValues().get(1)).containsEntry("slackMin", 0L).containsEntry("tripNumber", "TR-30");
    }

    @Test
    void atRiskListsRiskyShipmentsBySlackWithAProposal() {
        riskWorld();
        shipments.get(4).setRisk(Risk.MEDIUM);
        shipments.get(4).setNotifiedAt(NOW);

        List<OpsDtos.AtRiskShipment> list = service.atRisk(SCOPE);

        assertThat(list).extracting(OpsDtos.AtRiskShipment::number).containsExactly("S3", "S2", "S4", "S5");
        OpsDtos.AtRiskShipment s3 = list.getFirst();
        assertThat(s3.slackMin()).isZero();
        assertThat(s3.risk()).isEqualTo("HIGH");
        assertThat(s3.tripId()).isEqualTo("TR-30");
        assertThat(s3.replanDate()).isEqualTo("2026-11-30");
        assertThat(s3.proposedWindow().to()).isEqualTo(TimeSupport.hhmm(NOW.plus(Duration.ofHours(3))));
        OpsDtos.AtRiskShipment s4 = list.get(2);
        assertThat(s4.cause()).isEqualTo("Planowany przyjazd blisko końca okna dostawy");
        assertThat(s4.risk()).isEqualTo("MEDIUM");
        OpsDtos.AtRiskShipment s5 = list.get(3);
        assertThat(s5.risk()).as("computed LOW keeps the stored risk").isEqualTo("MEDIUM");
        assertThat(s5.cause()).isEqualTo("Przesyłka nie ma jeszcze kursu");
        assertThat(s5.notifiedAt()).isEqualTo(NOW.toString());
    }

    @Test
    void notifyAndShiftWindowActions() {
        riskWorld();
        ShipmentEn s3 = shipments.get(2);
        Instant from = s3.getWindowFrom();
        Instant to = s3.getWindowTo();

        OpsDtos.AtRiskActionResult notified = service.atRiskAction(SCOPE, s3.getId().toString(),
                new OpsDtos.AtRiskActionInput(null, "NOTIFY", "Opóźnienie"));
        assertThat(notified.action()).isEqualTo("NOTIFY");
        assertThat(notified.shipment().slackMin()).isZero();
        assertThat(s3.getNotifiedAt()).isEqualTo(NOW);
        assertThat(s3.getRisk()).isEqualTo(Risk.HIGH);

        service.atRiskAction(SCOPE, s3.getId().toString(), new OpsDtos.AtRiskActionInput(null, "SHIFT_WINDOW", null));
        assertThat(s3.getWindowFrom()).isEqualTo(from.plus(Duration.ofMinutes(60)));
        assertThat(s3.getWindowTo()).isEqualTo(to.plus(Duration.ofMinutes(60)));
        assertThat(s3.getRisk()).isEqualTo(Risk.MEDIUM);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> extra = ArgumentCaptor.forClass(Map.class);
        verify(events, times(2)).shipmentEvent(eq("DeliveryRiskChanged"), eq(s3), extra.capture());
        assertThat(extra.getAllValues().get(0)).containsEntry("action", "NOTIFY").containsEntry("message", "Opóźnienie")
                .containsEntry("risk", "HIGH").containsEntry("poolDate", "2026-11-27");
        assertThat(extra.getAllValues().get(1)).containsEntry("action", "SHIFT_WINDOW").containsEntry("slackMin", 60L);
    }

    @Test
    void replanTakesThePlannedShipmentOffItsTripToTheNextWorkday() {
        riskWorld();
        ShipmentEn s4 = shipments.get(3);
        UUID tripId = s4.getTripId();
        Instant from = s4.getWindowFrom();
        s4.setPickupEta(NOW);

        service.atRiskAction(SCOPE, s4.getId().toString(), new OpsDtos.AtRiskActionInput(null, "REPLAN", null));

        verify(editing).detachShipment(tripId, s4.getId());
        assertThat(s4.getTripId()).isNull();
        assertThat(s4.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
        assertThat(s4.getPoolDate()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(s4.getWindowFrom()).isEqualTo(from.plus(Duration.ofDays(3)));
        assertThat(s4.getDeliveryEta()).isNull();
        assertThat(s4.getPickupEta()).isNull();
        assertThat(s4.getRisk()).isEqualTo(Risk.LOW);

        ShipmentEn s2 = shipments.get(1);
        service.atRiskAction(SCOPE, s2.getId().toString(), new OpsDtos.AtRiskActionInput(null, "REPLAN", null));
        assertThat(s2.getStatus()).as("not planned yet: stays").isEqualTo(ShipmentStatus.AWAITING_READINESS);
        verify(editing, times(1)).detachShipment(any(), any());
    }

    @Test
    void invalidActionsAreRejected() {
        riskWorld();
        ShipmentEn s3 = shipments.get(2);
        assertThatThrownBy(() -> service.atRiskAction(SCOPE, s3.getId().toString(), new OpsDtos.AtRiskActionInput(null, "REPLAN", null)))
                .satisfies(e -> assertThat(code(e)).isEqualTo("SHIPMENT_ALREADY_PICKED_UP"));
        assertThatThrownBy(() -> service.atRiskAction(SCOPE, s3.getId().toString(), new OpsDtos.AtRiskActionInput(null, "PRAY", null)))
                .satisfies(e -> assertThat(code(e)).isEqualTo("AT_RISK_ACTION_UNKNOWN"));
        assertThatThrownBy(() -> service.atRiskAction(SCOPE, "nope", new OpsDtos.AtRiskActionInput(null, "NOTIFY", null)))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        s3.setCarrierCompanyId(UUID.randomUUID());
        assertThatThrownBy(() -> service.atRiskAction(SCOPE, s3.getId().toString(), new OpsDtos.AtRiskActionInput(null, "NOTIFY", null)))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        verify(events, never()).shipmentEvent(any(), any(), any());
    }

    // ------------------------------------------------------------------------------------------- settings

    @Test
    void settingsExposeThePlanningAndTariffParameters() {
        when(tariff.margin()).thenReturn(new BigDecimal("0.10"));
        when(tariff.dShare()).thenReturn(new BigDecimal("0.5"));
        when(tariff.forecastFill(CARRIER)).thenReturn(new BigDecimal("0.25"));
        assertThat(service.settings(SCOPE)).isEqualTo(new OpsDtos.PlanningSettings("15:00", "14:00", 0.10, 0.5, 0.25, 60));
    }
}
