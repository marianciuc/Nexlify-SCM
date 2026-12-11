package com.marianciuc.nexifly.logistic.ops;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DockSlotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DockSlotStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.HandlingUnitEn;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TransportDocumentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DockSlotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TransportDocumentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.planning.PlanningViews;
import com.marianciuc.nexifly.logistic.web.dto.DockDtos;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Dock slots (vault 38 §4): booking per pickup stop, carrier board and reminders, seller confirmation until 18:00 of
 * D−1, change requests, LIFO loading scans and the signed loading (seal mandatory on TRUCK/SEMI).
 */
class DockServiceTest {

    /** Friday 2026-11-27, 09:00 Warsaw; slots are for Monday 2026-11-30, confirm by Sunday 18:00. */
    static final Instant NOW = Instant.parse("2026-11-27T08:00:00Z");
    static final LocalDate TODAY = LocalDate.of(2026, 11, 27);
    static final LocalDate DAY = LocalDate.of(2026, 11, 30);
    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final CarrierScope SCOPE = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);
    static final UUID SELLER = UUID.randomUUID();
    static final UUID WAREHOUSE = UUID.randomUUID();

    final Json json = new Json(JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build());
    final DockSlotRepository slotRepo = mock(DockSlotRepository.class);
    final PickupPointRepository pickupPoints = mock(PickupPointRepository.class);
    final TripRepository trips = mock(TripRepository.class);
    final TripStopRepository stopRepo = mock(TripStopRepository.class);
    final ShipmentRepository shipmentRepo = mock(ShipmentRepository.class);
    final HandlingUnitRepository unitRepo = mock(HandlingUnitRepository.class);
    final VehicleTypeRepository types = mock(VehicleTypeRepository.class);
    final TransportDocumentRepository documents = mock(TransportDocumentRepository.class);
    final LogisticsEventPublisher events = mock(LogisticsEventPublisher.class);
    final PlanningViews views = mock(PlanningViews.class);
    final MutableClock clock = new MutableClock(NOW);
    final DockService service = new DockService(slotRepo, pickupPoints, trips, stopRepo, shipmentRepo, unitRepo, types,
            documents, events, views, new LogisticsProperties(CARRIER, null, null, null, null, null), json, clock);

    final VehicleTypeEn truck = TestTypes.truck();
    final TripEn trip = new TripEn();
    final PickupPointEn point = new PickupPointEn();
    final List<DockSlotEn> slots = new ArrayList<>();
    final List<TripStopEn> stops = new ArrayList<>();
    final List<HandlingUnitEn> units = new ArrayList<>();
    final List<TransportDocumentEn> docs = new ArrayList<>();
    ShipmentEn a;
    ShipmentEn b;
    TripStopEn pickup;
    TripStopEn deliveryA;
    TripStopEn deliveryB;

    @BeforeEach
    void setUp() {
        truck.setSealRequired(true);
        when(types.findById(truck.getCode())).thenReturn(Optional.of(truck));
        point.setWarehouseId(WAREHOUSE);
        point.setOwnerCompanyId(SELLER);
        point.setCode("SZZ-1");
        point.setDockCount(3);
        when(pickupPoints.findById(WAREHOUSE)).thenReturn(Optional.of(point));

        trip.setId(UUID.randomUUID());
        trip.setNumber("TR-0600");
        trip.setCarrierCompanyId(CARRIER);
        trip.setTripDate(DAY);
        trip.setStatus(TripStatus.APPROVED);
        trip.setVehicleTypeCode(truck.getCode());
        trip.setPlate("ZS 600AA");
        trip.setDriverName("Piotr");
        trip.setPlannedSeal("PL-1");
        trip.setRunId(1201L);
        when(trips.findById(any())).thenReturn(Optional.empty());
        when(trips.findById(trip.getId())).thenReturn(Optional.of(trip));
        when(trips.findAllById(any())).thenAnswer(inv -> {
            List<TripEn> found = new ArrayList<>();
            ((Iterable<?>) inv.getArgument(0)).forEach(id -> {
                if (trip.getId().equals(id)) {
                    found.add(trip);
                }
            });
            return found;
        });

        a = shipment("DST/2026/11/0011", "ZAM-11");
        b = shipment("DST/2026/11/0012", null);
        unit(a, "359012340000000017");
        unit(a, "359012340000000024");
        unit(b, "359012340000000031");
        pickup = stop(1, StopKind.PICKUP, "Agro-Pol", "10:00", a, b);
        pickup.setWarehouseId(WAREHOUSE);
        deliveryA = stop(2, StopKind.DELIVERY, "Bałtyk", "12:00", a);
        deliveryB = stop(3, StopKind.DELIVERY, "Morska", "14:00", b);
        when(stopRepo.findByTripIdOrderBySeq(trip.getId())).thenReturn(stops);
        when(unitRepo.findByShipmentIdInOrderBySeq(any())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return units.stream().filter(u -> ids.contains(u.getShipmentId())).toList();
        });
        when(slotRepo.findByCarrierCompanyIdAndSlotDateOrderByStartAt(eq(CARRIER), any())).thenAnswer(inv ->
                slots.stream().filter(s -> s.getSlotDate().equals(inv.getArgument(1))).toList());
        when(slotRepo.findByWarehouseOwnerIdAndSlotDateGreaterThanEqualOrderBySlotDateAscStartAtAsc(any(), any()))
                .thenAnswer(inv -> slots.stream().filter(s -> inv.getArgument(0).equals(s.getWarehouseOwnerId())
                        && !s.getSlotDate().isBefore(inv.getArgument(1))).toList());
        when(slotRepo.findById(any())).thenAnswer(inv ->
                slots.stream().filter(s -> s.getId().equals(inv.getArgument(0))).findFirst());
        when(slotRepo.save(any())).thenAnswer(inv -> {
            slots.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(documents.findByTripIdOrderByCreatedAt(trip.getId())).thenReturn(docs);
        when(views.shipmentsOf(any())).thenReturn(Map.of(a.getId().toString(), a, b.getId().toString(), b));
        when(views.slots(any(), anyInt())).thenReturn(List.of(new PlanningDtos.PlanPallet(3, null)));
        as(SELLER);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    static void as(UUID company) {
        SecurityContextHolder.getContext().setAuthentication(
                TestJwts.authentication(UUID.randomUUID(), company, Set.of("SELLER"), Set.of()));
    }

    ShipmentEn shipment(String number, String order) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber(number);
        s.setOrderNumber(order);
        s.setSellerCompanyId(SELLER);
        return s;
    }

    void unit(ShipmentEn s, String sscc) {
        HandlingUnitEn hu = new HandlingUnitEn();
        hu.setId(UUID.randomUUID());
        hu.setShipmentId(s.getId());
        hu.setSscc(sscc);
        hu.setWeightKg(250);
        units.add(hu);
    }

    TripStopEn stop(int seq, StopKind kind, String company, String eta, ShipmentEn... served) {
        TripStopEn st = new TripStopEn();
        st.setId(UUID.randomUUID());
        st.setTripId(trip.getId());
        st.setSeq(seq);
        st.setKind(kind);
        st.setCompany(company);
        st.setEta(eta);
        st.setPallets(served.length + 1);
        st.setShipmentIds(json.write(java.util.Arrays.stream(served).map(s -> s.getId().toString()).toList()));
        stops.add(st);
        return st;
    }

    DockSlotEn slot(DockSlotStatus status, String dock, String from, String to) {
        DockSlotEn s = new DockSlotEn();
        s.setId(UUID.randomUUID());
        s.setCarrierCompanyId(CARRIER);
        s.setSlotDate(DAY);
        s.setWarehouseId(WAREHOUSE);
        s.setWarehouseOwnerId(SELLER);
        s.setWarehouseLabel("SZZ-1 · Agro-Pol");
        s.setDock(dock);
        s.setStartAt(TimeSupport.at(DAY, from));
        s.setEndAt(TimeSupport.at(DAY, to));
        s.setTripId(trip.getId());
        s.setStopId(pickup.getId());
        s.setRef("DST/0011");
        s.setStatus(status);
        slots.add(s);
        return s;
    }

    static String code(Throwable e) {
        return ((DomainException) e).getCode();
    }

    // ------------------------------------------------------------------------------------------- creation

    @Test
    void approvedTripBooksASlotPerPickupStopOnAFreeDock() {
        slot(DockSlotStatus.CONFIRMED, "Rampa 1", "09:30", "10:30");
        slot(DockSlotStatus.CANCELLED, "Rampa 2", "10:00", "11:00");
        TripStopEn foreign = stop(4, StopKind.PICKUP, "Bez magazynu", "15:00", b);
        foreign.setPallets(10);
        int before = slots.size();

        service.createForTrip(trip, stops, Map.of(a.getId().toString(), a, b.getId().toString(), b));

        List<DockSlotEn> created = slots.subList(before, slots.size());
        assertThat(created).hasSize(2);
        DockSlotEn first = created.get(0);
        assertThat(first.getDock()).as("Rampa 1 busy, cancelled slot ignored").isEqualTo("Rampa 2");
        assertThat(first.getStartAt()).isEqualTo(TimeSupport.at(DAY, "10:00"));
        assertThat(Duration.between(first.getStartAt(), first.getEndAt())).as("30 + 2·3 → 45 min")
                .isEqualTo(Duration.ofMinutes(45));
        assertThat(first.getWarehouseOwnerId()).isEqualTo(SELLER);
        assertThat(first.getWarehouseLabel()).isEqualTo("SZZ-1 · Agro-Pol");
        assertThat(first.getRef()).isEqualTo("DST/0011");
        assertThat(first.getStatus()).isEqualTo(DockSlotStatus.PROPOSED);
        assertThat(first.getStopId()).isEqualTo(pickup.getId());
        DockSlotEn second = created.get(1);
        assertThat(second.getWarehouseId()).isNull();
        assertThat(second.getWarehouseOwnerId()).as("seller of the served shipment").isEqualTo(SELLER);
        assertThat(second.getWarehouseLabel()).isEqualTo("Bez magazynu");
        assertThat(Duration.between(second.getStartAt(), second.getEndAt())).isEqualTo(Duration.ofMinutes(60));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(events, times(2)).publish(eq("DockSlotsAssigned"), eq("DockSlot"), any(), payload.capture());
        Map<String, Object> p = payload.getAllValues().get(0);
        assertThat(p).containsEntry("sellerCompanyId", SELLER).containsEntry("warehouseId", WAREHOUSE)
                .containsEntry("date", "2026-11-30").containsEntry("reminder", false)
                .containsEntry("confirmBy", "2026-11-29T17:00:00Z");
        assertThat((List<?>) p.get("slots")).hasSize(1);
    }

    @Test
    void allDocksBusyFallsBackToTheFirstAndConfirmByIsTheEveningBefore() {
        point.setDockCount(1);
        slot(DockSlotStatus.CONFIRMED, "Rampa 1", "09:00", "12:00");
        service.createForTrip(trip, List.of(pickup), Map.of());
        assertThat(slots.getLast().getDock()).isEqualTo("Rampa 1");
        assertThat(slots.getLast().getRef()).isNull();
        assertThat(DockService.confirmBy(DAY)).isEqualTo(Instant.parse("2026-11-29T17:00:00Z"));
    }

    @Test
    void cancellingATripCancelsItsSlots() {
        DockSlotEn s = slot(DockSlotStatus.CONFIRMED, "Rampa 1", "09:00", "10:00");
        when(slotRepo.findByTripId(trip.getId())).thenReturn(List.of(s));
        service.cancelForTrip(trip.getId());
        assertThat(s.getStatus()).isEqualTo(DockSlotStatus.CANCELLED);
    }

    // ------------------------------------------------------------------------------------------- carrier board

    @Test
    void boardListsTheSlotsOfTheDayWithTripNumbers() {
        DockSlotEn s1 = slot(DockSlotStatus.PROPOSED, "Rampa 2", "10:00", "10:45");
        s1.setInfeasible(true);
        DockSlotEn s2 = slot(DockSlotStatus.CONFIRMED, "Rampa 1", "11:00", "11:30");
        s2.setTripId(UUID.randomUUID());
        s2.setRemindedAt(NOW);

        OpsDtos.DockBoard board = service.board(SCOPE, DAY);

        assertThat(board.date()).isEqualTo("2026-11-30");
        assertThat(board.deadline()).isEqualTo("18:00");
        assertThat(board.docks()).containsExactly("Rampa 1", "Rampa 2");
        assertThat(board.slots()).extracting(OpsDtos.DockBoardSlot::status).containsExactly("PROPOSED", "CONFIRMED");
        assertThat(board.confirmations().get(0).tripId()).isEqualTo("TR-0600");
        assertThat(board.confirmations().get(0).infeasible()).isTrue();
        assertThat(board.confirmations().get(1).tripId()).isEmpty();
        assertThat(board.confirmations().get(1).infeasible()).isNull();
        assertThat(board.confirmations().get(1).remindedAt()).isEqualTo(NOW.toString());
    }

    @Test
    void boardDefaultsToTomorrowUnlessOnlyTodayHasSlots() {
        OpsDtos.DockBoard empty = service.board(SCOPE, null);
        assertThat(empty.date()).isEqualTo("2026-11-28");
        assertThat(empty.docks()).containsExactly("Rampa 1", "Rampa 2", "Rampa 3", "Rampa 4");

        slot(DockSlotStatus.PROPOSED, "Rampa 1", "10:00", "11:00").setSlotDate(TODAY);
        assertThat(service.board(SCOPE, null).date()).isEqualTo("2026-11-27");
    }

    @Test
    void remindSendsTheProposedSlotsAndReportsTheInfeasibleOnes() {
        DockSlotEn pending = slot(DockSlotStatus.PROPOSED, "Rampa 1", "10:00", "10:45");
        DockSlotEn infeasible = slot(DockSlotStatus.PROPOSED, "Rampa 2", "10:00", "10:45");
        infeasible.setInfeasible(true);
        DockSlotEn confirmed = slot(DockSlotStatus.CONFIRMED, "Rampa 3", "10:00", "10:45");
        DockSlotEn orphan = slot(DockSlotStatus.PROPOSED, "Rampa 3", "12:00", "12:45");
        orphan.setWarehouseId(null);
        orphan.setTripId(null);

        OpsDtos.DockReminderResult r = service.remind(SCOPE, DAY);

        assertThat(r.sent()).isEqualTo(2);
        assertThat(r.infeasible()).containsExactly("TR-0600");
        assertThat(pending.getRemindedAt()).isEqualTo(NOW);
        assertThat(orphan.getRemindedAt()).isEqualTo(NOW);
        assertThat(infeasible.getRemindedAt()).isNull();
        assertThat(confirmed.getRemindedAt()).isNull();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(events, times(2)).publish(eq("DockSlotsAssigned"), eq("DockSlot"), any(), payload.capture());
        assertThat(payload.getAllValues()).allSatisfy(p -> assertThat(p).containsEntry("reminder", true));
    }

    // ------------------------------------------------------------------------------------------- seller day

    @Test
    void loadingDayShowsTheBookingsWithLifoUnitsDocumentsAndPlan() {
        DockSlotEn s = slot(DockSlotStatus.PROPOSED, "Rampa 5", "10:00", "10:45");
        s.setRequestedStart(TimeSupport.at(DAY, "11:00"));
        s.setRequestedEnd(TimeSupport.at(DAY, "11:45"));
        s.setRequestedReason("wózek");
        docs.add(doc(DocumentKind.CMR, null));
        docs.add(doc(DocumentKind.WZ, 1));
        docs.add(doc(DocumentKind.WZ, 2));
        docs.add(doc(DocumentKind.POD, 1));

        DockDtos.LoadingDay day = service.today();

        assertThat(day.warehouseCode()).isEqualTo("SZZ-1");
        assertThat(day.date()).isEqualTo("2026-11-30");
        assertThat(day.planNo()).isEqualTo("PLAN/1201");
        assertThat(day.confirmBy()).isEqualTo("2026-11-29T17:00:00Z");
        assertThat(day.docks()).extracting(DockDtos.DockRef::id).containsExactly("Rampa 1", "Rampa 2", "Rampa 3", "Rampa 5");
        DockDtos.DockBooking booking = day.bookings().getFirst();
        assertThat(booking.tripNo()).isEqualTo("TR-0600");
        assertThat(booking.vehicle()).isEqualTo(new DockDtos.VehicleRef("ZS 600AA", "TRUCK"));
        assertThat(booking.driverName()).isEqualTo("Piotr");
        assertThat(booking.unitCount()).isEqualTo(3);
        assertThat(booking.units()).extracting(DockDtos.LoadingUnit::stop).as("later stops first").containsExactly(3, 2, 2);
        assertThat(booking.units()).noneMatch(DockDtos.LoadingUnit::scanned);
        assertThat(booking.requestedWindow().reason()).isEqualTo("wózek");
        assertThat(booking.sealNo()).as("planned seal until loaded").isEqualTo("PL-1");
        assertThat(booking.plan()).hasSize(1);
        assertThat(booking.documents()).extracting(DockDtos.LoadingDocument::kind).containsExactly("CMR", "WZ");
        assertThat(booking.documents()).extracting(DockDtos.LoadingDocument::status).containsExactly("TO_SIGN", "READY");
        assertThat(booking.documents().get(1).caption()).isEqualTo("wydanie · ZAM-11");
        assertThat(booking.documentNo()).isEqualTo("DST/0011");
    }

    @Test
    void loadingDayWithoutSlotsUsesTheSellersFirstPickupPoint() {
        as(UUID.randomUUID());
        assertThat(service.today().warehouseCode()).isEmpty();

        UUID other = UUID.randomUUID();
        as(other);
        PickupPointEn own = new PickupPointEn();
        own.setCode("WAW-1");
        own.setDockCount(0);
        when(pickupPoints.findByOwnerCompanyIdOrderByCode(other)).thenReturn(List.of(own));
        DockDtos.LoadingDay day = service.today();
        assertThat(day.warehouseCode()).isEqualTo("WAW-1");
        assertThat(day.date()).isEqualTo("2026-11-27");
        assertThat(day.planNo()).isEmpty();
        assertThat(day.docks()).hasSize(1);
        assertThat(day.bookings()).isEmpty();
    }

    @Test
    void bookingOfASlotWithoutTripShowsOnlyTheSlot() {
        DockSlotEn s = slot(DockSlotStatus.LOADED, "Rampa 1", "10:00", "10:45");
        s.setTripId(null);
        s.setRef(null);
        s.setSealNo("PL-9");
        DockDtos.DockBooking booking = service.today().bookings().getFirst();
        assertThat(booking.tripNo()).isNull();
        assertThat(booking.vehicle()).isNull();
        assertThat(booking.units()).isEmpty();
        assertThat(booking.plan()).isNull();
        assertThat(booking.documentNo()).isEmpty();
        assertThat(booking.sealNo()).isEqualTo("PL-9");
    }

    TransportDocumentEn doc(DocumentKind kind, Integer stopSeq) {
        TransportDocumentEn d = new TransportDocumentEn();
        d.setId(UUID.randomUUID());
        d.setNumber(kind + "/1");
        d.setKind(kind);
        d.setStopSeq(stopSeq);
        d.setTripId(trip.getId());
        d.setStatus(DocumentStatus.ISSUED);
        return d;
    }

    // ------------------------------------------------------------------------------------------- confirm / change

    @Test
    void sellerConfirmsProposedSlotsUntilTheDeadline() {
        DockSlotEn s = slot(DockSlotStatus.PROPOSED, "Rampa 1", "10:00", "10:45");
        DockSlotEn loading = slot(DockSlotStatus.IN_LOADING, "Rampa 2", "10:00", "10:45");

        service.confirm(List.of(s.getId().toString(), loading.getId().toString()));
        assertThat(s.getStatus()).isEqualTo(DockSlotStatus.CONFIRMED);
        assertThat(loading.getStatus()).isEqualTo(DockSlotStatus.IN_LOADING);
        assertThat(service.confirm(null).bookings()).hasSize(2);

        clock.advance(Duration.ofDays(3));
        assertThatThrownBy(() -> service.confirm(List.of(s.getId().toString())))
                .satisfies(e -> assertThat(code(e)).isEqualTo("DOCK_SLOT_LOCKED"));
    }

    @Test
    void slotsOfOtherSellersAreInvisibleButTheCarrierSeesThem() {
        DockSlotEn s = slot(DockSlotStatus.PROPOSED, "Rampa 1", "10:00", "10:45");
        as(UUID.randomUUID());
        assertThatThrownBy(() -> service.start(s.getId().toString()))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> service.start("not-a-uuid"))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> service.start(UUID.randomUUID().toString()))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        as(CARRIER);
        service.start(s.getId().toString());
        assertThat(s.getStatus()).isEqualTo(DockSlotStatus.IN_LOADING);
    }

    @Test
    void feasibleChangeRequestIsRecordedAndPublished() {
        DockSlotEn s = slot(DockSlotStatus.CONFIRMED, "Rampa 1", "10:00", "10:45");
        s.setInfeasible(true);
        slot(DockSlotStatus.CONFIRMED, "Rampa 1", "12:00", "13:00");

        service.changeRequest(s.getId().toString(), new DockDtos.ChangeRequestInput(null,
                TimeSupport.at(DAY, "13:00").toString(), TimeSupport.at(DAY, "13:45").toString(), "dostawa palet"));

        assertThat(s.getRequestedStart()).isEqualTo(TimeSupport.at(DAY, "13:00"));
        assertThat(s.getRequestedEnd()).isEqualTo(TimeSupport.at(DAY, "13:45"));
        assertThat(s.getRequestedReason()).isEqualTo("dostawa palet");
        assertThat(s.isInfeasible()).isFalse();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(events).publish(eq("DockSlotChanged"), eq("DockSlot"), eq(s.getId()), payload.capture());
        assertThat(payload.getValue()).containsEntry("reason", "dostawa palet").containsEntry("sellerCompanyId", SELLER);
    }

    @Test
    void infeasibleChangeRequestIsRejectedWithAProposal() {
        DockSlotEn s = slot(DockSlotStatus.PROPOSED, "Rampa 1", "10:00", "10:45");
        slot(DockSlotStatus.CONFIRMED, "Rampa 1", "06:00", "07:00");

        assertThatThrownBy(() -> service.changeRequest(s.getId().toString(), new DockDtos.ChangeRequestInput(null,
                TimeSupport.at(DAY, "06:30").toString(), TimeSupport.at(DAY, "06:40").toString(), "x")))
                .satisfies(e -> {
                    assertThat(code(e)).isEqualTo("DOCK_SLOT_INFEASIBLE");
                    assertThat(e.getMessage()).contains("proposal 07:00–07:30");
                });
        assertThat(s.isInfeasible()).isTrue();
        assertThat(s.getRequestedStart()).isNull();

        for (String[] w : new String[][]{{"05:00", "06:00"}, {"17:30", "18:30"}, {"12:00", "11:00"}}) {
            assertThatThrownBy(() -> service.changeRequest(s.getId().toString(), new DockDtos.ChangeRequestInput(null,
                    TimeSupport.at(DAY, w[0]).toString(), TimeSupport.at(DAY, w[1]).toString(), "x")))
                    .satisfies(e -> assertThat(code(e)).isEqualTo("DOCK_SLOT_INFEASIBLE"));
        }
        verify(events, never()).publish(eq("DockSlotChanged"), any(), any(), any());
    }

    @Test
    void slotInLoadingCannotBeMoved() {
        for (DockSlotStatus st : List.of(DockSlotStatus.IN_LOADING, DockSlotStatus.LOADED, DockSlotStatus.SHORT_LOADED)) {
            DockSlotEn s = slot(st, "Rampa 1", "10:00", "10:45");
            assertThatThrownBy(() -> service.changeRequest(s.getId().toString(),
                    new DockDtos.ChangeRequestInput(null, NOW.toString(), NOW.toString(), "x")))
                    .satisfies(e -> assertThat(code(e)).isEqualTo("DOCK_SLOT_LOCKED"));
        }
    }

    // ------------------------------------------------------------------------------------------- loading

    @Test
    void scansFollowLifoAndUnknownCodesAreRecorded() {
        DockSlotEn s = slot(DockSlotStatus.CONFIRMED, "Rampa 1", "10:00", "10:45");

        assertThatThrownBy(() -> service.scan(s.getId().toString(), "999"))
                .satisfies(e -> assertThat(code(e)).isEqualTo("HU_UNKNOWN"));
        assertThatThrownBy(() -> service.scan(s.getId().toString(), "999"))
                .satisfies(e -> assertThat(code(e)).isEqualTo("HU_UNKNOWN"));
        assertThat(json.tree(s.getForeignScans()).size()).as("deduplicated").isEqualTo(1);
        assertThat(json.tree(s.getForeignScans()).path(0).path("code").asString()).isEqualTo("HU_UNKNOWN");

        assertThatThrownBy(() -> service.scan(s.getId().toString(), "359012340000000017"))
                .satisfies(e -> {
                    assertThat(code(e)).isEqualTo("HU_WRONG_STOP");
                    assertThat(e.getMessage()).contains("unit for stop 2, next is stop 3");
                });

        service.scan(s.getId().toString(), "00359012340000000031");
        assertThat(s.getStatus()).isEqualTo(DockSlotStatus.IN_LOADING);
        DockDtos.LoadingDay day = service.scan(s.getId().toString(), "359012340000000017");
        service.scan(s.getId().toString(), "359012340000000017");
        assertThat(json.strings(s.getScanned())).containsExactly("359012340000000031", "359012340000000017");
        assertThat(day.bookings().getFirst().units()).extracting(DockDtos.LoadingUnit::scanned)
                .containsExactly(true, true, false);
        assertThat(day.bookings().getFirst().foreignScans()).hasSize(1);
    }

    @Test
    void scanOfASlotWhoseTripIsGoneIsNotFound() {
        DockSlotEn s = slot(DockSlotStatus.CONFIRMED, "Rampa 1", "10:00", "10:45");
        s.setTripId(UUID.randomUUID());
        assertThatThrownBy(() -> service.scan(s.getId().toString(), "1"))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> service.complete(s.getId().toString(),
                new DockDtos.CompleteLoadingInput(null, "PL", null, null, null)))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
    }

    @Test
    void completingRequiresTheSealOnATruckAndMarksShortLoads() {
        DockSlotEn s = slot(DockSlotStatus.IN_LOADING, "Rampa 1", "10:00", "10:45");
        assertThatThrownBy(() -> service.complete(s.getId().toString(),
                new DockDtos.CompleteLoadingInput(null, "  ", null, null, null)))
                .satisfies(e -> assertThat(code(e)).isEqualTo("SEAL_REQUIRED"));

        service.scan(s.getId().toString(), "359012340000000031");
        DockDtos.LoadingDay day = service.complete(s.getId().toString(),
                new DockDtos.CompleteLoadingInput(null, " PL-77 ", "Piotr", "Magazynier", "brak palety"));

        assertThat(s.getStatus()).isEqualTo(DockSlotStatus.SHORT_LOADED);
        assertThat(s.getShortReason()).isEqualTo("brak palety");
        assertThat(s.getSealNo()).isEqualTo("PL-77");
        assertThat(pickup.getSealNumber()).isEqualTo("PL-77");
        assertThat(pickup.getSealRecordedAt()).isEqualTo(NOW);
        assertThat(pickup.getSealPhotos()).isZero();
        assertThat(day.bookings().getFirst().documents()).isEmpty();

        docs.add(doc(DocumentKind.CMR, null));
        service.scan(s.getId().toString(), "359012340000000017");
        service.scan(s.getId().toString(), "359012340000000024");
        pickup.setSealNumber("PL-OLD");
        day = service.complete(s.getId().toString(), new DockDtos.CompleteLoadingInput(null, "PL-78", null, null, "x"));
        assertThat(s.getStatus()).isEqualTo(DockSlotStatus.LOADED);
        assertThat(s.getShortReason()).isNull();
        assertThat(pickup.getSealNumber()).as("seal already recorded on the stop").isEqualTo("PL-OLD");
        assertThat(day.bookings().getFirst().documents().getFirst().status()).isEqualTo("SIGNED");
    }

    @Test
    void vanLoadingNeedsNoSeal() {
        VehicleTypeEn van = TestTypes.van();
        when(types.findById(van.getCode())).thenReturn(Optional.of(van));
        trip.setVehicleTypeCode(van.getCode());
        DockSlotEn s = slot(DockSlotStatus.IN_LOADING, "Rampa 1", "10:00", "10:45");
        service.complete(s.getId().toString(), new DockDtos.CompleteLoadingInput(null, null, null, null, null));
        assertThat(s.getStatus()).isEqualTo(DockSlotStatus.SHORT_LOADED);
        assertThat(s.getSealNo()).isNull();
        assertThat(pickup.getSealNumber()).isNull();
    }

    @Test
    void unitAndShipmentHelpers() {
        assertThat(service.unitsOf(List.of())).isEmpty();
        assertThat(service.unitsOf(List.of(b.getId()))).hasSize(1);
        assertThat(service.shipments(List.of())).isEmpty();
        when(shipmentRepo.findByIdIn(List.of(a.getId()))).thenReturn(List.of(a));
        assertThat(service.shipments(List.of(a.getId()))).containsExactly(a);
    }
}
