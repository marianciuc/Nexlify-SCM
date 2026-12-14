package com.marianciuc.nexifly.logistic.trip;

import java.math.BigDecimal;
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
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DriverActionEn;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.VehicleStatus;
import com.marianciuc.nexifly.logistic.domain.HandlingUnitEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TransportDocumentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DriverActionRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TransportDocumentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.ops.DocumentService;
import com.marianciuc.nexifly.logistic.planning.PlanningViews;
import com.marianciuc.nexifly.logistic.pod.PodPhotoStore;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos.DriverEvent;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos.DriverEventResult;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos.DriverScanResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Driver app (SCR-501…508): the trip state machine driven by offline-queue events — start, arrive, scan, seal,
 * pickup, delivery, failure, finish — with the shipment transitions and the events/documents they emit.
 */
class DriverServiceTest {

    /** Friday 2026-11-27, 09:00 Warsaw. */
    static final Instant NOW = Instant.parse("2026-11-27T08:00:00Z");
    static final LocalDate TODAY = LocalDate.of(2026, 11, 27);
    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final CarrierScope SCOPE = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);
    static final UUID USER = UUID.randomUUID();

    final Json json = new Json(JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build());
    final DriverRepository drivers = mock(DriverRepository.class);
    final TripRepository trips = mock(TripRepository.class);
    final TripStopRepository stopRepo = mock(TripStopRepository.class);
    final ShipmentRepository shipmentRepo = mock(ShipmentRepository.class);
    final HandlingUnitRepository unitRepo = mock(HandlingUnitRepository.class);
    final VehicleRepository vehicles = mock(VehicleRepository.class);
    final VehicleTypeRepository types = mock(VehicleTypeRepository.class);
    final TransportDocumentRepository documentRepo = mock(TransportDocumentRepository.class);
    final DriverActionRepository actions = mock(DriverActionRepository.class);
    final DocumentService documents = mock(DocumentService.class);
    final LogisticsEventPublisher events = mock(LogisticsEventPublisher.class);
    final PlanningViews views = mock(PlanningViews.class);
    final PodPhotoStore podPhotos = mock(PodPhotoStore.class);
    final MutableClock clock = new MutableClock(NOW);
    DriverService service;

    final DriverEn driver = new DriverEn();
    final TripEn trip = new TripEn();
    final VehicleEn vehicle = new VehicleEn();
    final VehicleTypeEn truck = TestTypes.truck();
    final List<TripStopEn> stops = new ArrayList<>();
    final List<ShipmentEn> shipments = new ArrayList<>();
    final List<HandlingUnitEn> units = new ArrayList<>();
    final List<TransportDocumentEn> docs = new ArrayList<>();
    ShipmentEn a;
    ShipmentEn b;
    TripStopEn pickup;
    TripStopEn deliveryA;
    TripStopEn deliveryB;
    int eventSeq;

    @BeforeEach
    void setUp() {
        service = new DriverService(drivers, trips, stopRepo, shipmentRepo, unitRepo, vehicles, types, documentRepo,
                actions, documents, events, views, new LogisticsProperties(CARRIER, null, null, null, null, null), json,
                clock);
        service.setPodPhotos(podPhotos);
        SecurityContextHolder.getContext().setAuthentication(
                TestJwts.authentication(USER, CARRIER, Set.of("DRIVER"), Set.of()));

        driver.setId(UUID.randomUUID());
        driver.setUserId(USER);
        driver.setCarrierCompanyId(CARRIER);
        driver.setStatus(DriverStatus.ACTIVE);
        when(drivers.findByUserId(USER)).thenReturn(Optional.of(driver));

        truck.setSealRequired(true);
        when(types.findById(truck.getCode())).thenReturn(Optional.of(truck));

        vehicle.setId(UUID.randomUUID());
        vehicle.setOdometerKm(120_000);
        when(vehicles.findById(vehicle.getId())).thenReturn(Optional.of(vehicle));

        trip.setId(UUID.randomUUID());
        trip.setNumber("TR-0501");
        trip.setCarrierCompanyId(CARRIER);
        trip.setTripDate(TODAY);
        trip.setStatus(TripStatus.APPROVED);
        trip.setVehicleId(vehicle.getId());
        trip.setVehicleTypeCode(truck.getCode());
        trip.setPlate("ZS 12345");
        trip.setDepotCode("SZZ");
        trip.setDriverId(driver.getId());
        trip.setPlannedKm(250);
        trip.setPlannedDurationMin(480);
        trip.setPlannedCost(new BigDecimal("1500.00"));
        trip.setPlannedSeal("PL-778");
        when(trips.findByDriverIdAndTripDateAndStatusInOrderByStartTime(eq(driver.getId()), eq(TODAY), any()))
                .thenReturn(List.of(trip));
        when(trips.findByCarrierCompanyIdAndNumber(any(), anyString())).thenReturn(Optional.empty());
        when(trips.findByCarrierCompanyIdAndNumber(any(), eq("TR-0501"))).thenReturn(Optional.of(trip));
        when(trips.findById(any())).thenReturn(Optional.empty());
        when(trips.findById(trip.getId())).thenReturn(Optional.of(trip));

        a = shipment("DST/2026/11/0001");
        b = shipment("DST/2026/11/0002");
        a.setLines(json.write(List.of(Map.of("offerId", "o-gloves", "sku", "5901234000011", "name", "Rękawice"))));
        unit(a, "359012340000000017");
        unit(a, "359012340000000024");
        unit(b, "359012340000000031");
        pickup = stop(1, StopKind.PICKUP, "Agro-Pol", a, b);
        pickup.setPlace("Szczecin");
        deliveryA = stop(2, StopKind.DELIVERY, "Bałtyk", a);
        deliveryA.setContactName("Jan");
        deliveryA.setContactPhone("+48 600 000 000");
        deliveryB = stop(3, StopKind.DELIVERY, "Morska", b);

        when(stopRepo.findByTripIdOrderBySeq(trip.getId())).thenReturn(stops);
        when(shipmentRepo.findByIdIn(any())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return shipments.stream().filter(s -> ids.contains(s.getId())).toList();
        });
        when(unitRepo.findByShipmentIdInOrderBySeq(any())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return units.stream().filter(u -> ids.contains(u.getShipmentId())).toList();
        });
        when(unitRepo.findByShipmentIdOrderBySeq(any())).thenAnswer(inv ->
                units.stream().filter(u -> u.getShipmentId().equals(inv.getArgument(0))).toList());
        when(unitRepo.findBySscc(anyString())).thenAnswer(inv ->
                units.stream().filter(u -> u.getSscc().equals(inv.getArgument(0))).findFirst());
        when(actions.findById(anyString())).thenReturn(Optional.empty());
        when(documentRepo.findByTripIdOrderByCreatedAt(trip.getId())).thenReturn(docs);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    ShipmentEn shipment(String number) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber(number);
        s.setOrderId(UUID.randomUUID());
        s.setStatus(ShipmentStatus.PLANNED);
        s.setTripId(trip.getId());
        s.setPoolDate(TODAY);
        s.setWindowFrom(NOW.minus(Duration.ofHours(1)));
        s.setWindowTo(NOW.plus(Duration.ofHours(3)));
        shipments.add(s);
        return s;
    }

    HandlingUnitEn unit(ShipmentEn s, String sscc) {
        HandlingUnitEn hu = new HandlingUnitEn();
        hu.setId(UUID.randomUUID());
        hu.setShipmentId(s.getId());
        hu.setSscc(sscc);
        hu.setWeightKg(300);
        hu.setSeq(units.size() + 1);
        units.add(hu);
        return hu;
    }

    TripStopEn stop(int seq, StopKind kind, String company, ShipmentEn... served) {
        TripStopEn st = new TripStopEn();
        st.setId(UUID.randomUUID());
        st.setTripId(trip.getId());
        st.setSeq(seq);
        st.setKind(kind);
        st.setCompany(company);
        st.setWindowFrom("08:00");
        st.setWindowTo("16:00");
        st.setEta("09:00");
        st.setPallets(served.length);
        st.setWeightKg(321.04);
        st.setShipmentIds(json.write(java.util.Arrays.stream(served).map(s -> s.getId().toString()).toList()));
        stops.add(st);
        return st;
    }

    DriverEventResult send(String type, Map<String, Object> payload) {
        return service.handle(SCOPE, "driver@nexlify.pl", null, new DriverEvent("evt-" + (++eventSeq), type, null, payload, null));
    }

    DriverEventResult at(TripStopEn stop, String type, Object... kv) {
        Map<String, Object> p = new java.util.LinkedHashMap<>();
        p.put("stopId", stop.getId().toString());
        for (int i = 0; i < kv.length; i += 2) {
            p.put((String) kv[i], kv[i + 1]);
        }
        return send(type, p);
    }

    static String code(Throwable e) {
        return ((DomainException) e).getCode();
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> shipmentEvent(String type, ShipmentEn s) {
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(events).shipmentEvent(eq(type), eq(s), captor.capture());
        return captor.getValue();
    }

    void start() {
        send("TRIP_STARTED", Map.of("odometer", 120_100));
    }

    // ------------------------------------------------------------------------------------------- identity

    @Test
    void driverIsBoundByEmailOnFirstUseOtherwiseNotFound() {
        when(drivers.findByUserId(USER)).thenReturn(Optional.empty());
        DriverEn invited = new DriverEn();
        invited.setId(UUID.randomUUID());
        invited.setStatus(DriverStatus.INVITED);
        when(drivers.findByCarrierCompanyIdAndEmailIgnoreCase(CARRIER, "anna@nexlify.pl")).thenReturn(Optional.of(invited));

        DriverEn bound = service.currentDriver(SCOPE, " anna@nexlify.pl ");
        assertThat(bound).isSameAs(invited);
        assertThat(bound.getUserId()).isEqualTo(USER);
        assertThat(bound.getStatus()).isEqualTo(DriverStatus.ACTIVE);

        DriverEn taken = new DriverEn();
        taken.setUserId(UUID.randomUUID());
        when(drivers.findByCarrierCompanyIdAndEmailIgnoreCase(CARRIER, "other@nexlify.pl")).thenReturn(Optional.of(taken));
        for (String email : new String[]{"other@nexlify.pl", "", null}) {
            assertThatThrownBy(() -> service.currentDriver(SCOPE, email)).isInstanceOf(DomainException.class)
                    .satisfies(e -> {
                        assertThat(code(e)).isEqualTo("DRIVER_NOT_FOUND");
                        assertThat(((DomainException) e).getHttpStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    });
        }
    }

    @Test
    void todayShowsTheTripOfTheDayPreferringTheOneInProgress() {
        TripEn done = new TripEn();
        done.setId(UUID.randomUUID());
        done.setStatus(TripStatus.COMPLETED);
        when(trips.findByDriverIdAndTripDateAndStatusInOrderByStartTime(eq(driver.getId()), eq(TODAY), any()))
                .thenReturn(List.of(done, trip));

        DriverDtos.DriverTrip view = service.today(SCOPE, "driver@nexlify.pl");

        assertThat(view.number()).isEqualTo("TR-0501");
        assertThat(view.status()).isEqualTo("PLANNED");
        assertThat(view.vehicleType()).isEqualTo("TRUCK");
        assertThat(view.plannedSeal()).isEqualTo("PL-778");
        assertThat(view.odometer()).as("vehicle odometer before the trip").isEqualTo(120_000);
        assertThat(view.stops()).extracting(DriverDtos.DriverStop::status).containsExactly("current", "upcoming", "upcoming");
        DriverDtos.DriverStop first = view.stops().getFirst();
        assertThat(first.type()).isEqualTo("pickup");
        assertThat(first.name()).isEqualTo("Agro-Pol · Szczecin");
        assertThat(first.weightKg()).isEqualTo(321.0);
        assertThat(first.units()).hasSize(3);
        assertThat(first.units()).extracting(DriverDtos.DriverHandlingUnit::forStop).containsExactly(2, 2, 3);
        assertThat(first.units()).extracting(DriverDtos.DriverHandlingUnit::label)
                .containsExactly("Paleta 1", "Paleta 2", "Paleta 3");
        assertThat(view.stops().get(1).contact()).isEqualTo(new DriverDtos.Contact("Jan", "+48 600 000 000"));
        assertThat(view.stops().get(1).units()).extracting(DriverDtos.DriverHandlingUnit::forStop).containsExactly(2, 2);

        when(trips.findByDriverIdAndTripDateAndStatusInOrderByStartTime(eq(driver.getId()), eq(TODAY), any()))
                .thenReturn(List.of());
        assertThat(service.today(SCOPE, "driver@nexlify.pl")).isNull();
    }

    @Test
    void tripIsResolvedByNumberOrIdAndOnlyForItsDriver() {
        DriverEventResult byId = service.handle(SCOPE, null, trip.getId().toString(),
                new DriverEvent("e-1", "TRIP_STARTED", null, null, null));
        assertThat(byId.trip().status()).isEqualTo("IN_PROGRESS");
        DriverEventResult byNumber = service.handle(SCOPE, null, null, new DriverEvent("e-2", "TRIP_STARTED", "TR-0501", Map.of(), null));
        assertThat(byNumber.trip().number()).isEqualTo("TR-0501");

        for (String ref : List.of("TR-9999", "not-a-uuid", UUID.randomUUID().toString())) {
            assertThatThrownBy(() -> service.handle(SCOPE, null, ref, new DriverEvent("e-x", "TRIP_STARTED", null, Map.of(), null)))
                    .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        }
        trip.setDriverId(UUID.randomUUID());
        assertThatThrownBy(() -> service.handle(SCOPE, null, "TR-0501", new DriverEvent("e-y", "TRIP_STARTED", null, Map.of(), null)))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        when(trips.findByDriverIdAndTripDateAndStatusInOrderByStartTime(any(), any(), any())).thenReturn(List.of());
        assertThatThrownBy(() -> send("TRIP_STARTED", Map.of())).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
    }

    // ------------------------------------------------------------------------------------------- start / guards

    @Test
    void startPutsTheTripAndVehicleOnRouteOnce() {
        DriverEventResult r = send("TRIP_STARTED", Map.of("odometer", 120_100));

        assertThat(trip.getStatus()).isEqualTo(TripStatus.IN_PROGRESS);
        assertThat(trip.getStartedAt()).isEqualTo(NOW);
        assertThat(trip.getStartOdometer()).isEqualTo(120_100);
        assertThat(vehicle.getStatus()).isEqualTo(VehicleStatus.ON_ROUTE);
        assertThat(vehicle.getOdometerKm()).isEqualTo(120_100);
        assertThat(r.trip().status()).isEqualTo("IN_PROGRESS");
        assertThat(r.scan()).isNull();
        verify(documents).setStatus(trip.getId(), DocumentKind.LOAD_PLAN, DocumentStatus.DONE);
        ArgumentCaptor<DriverActionEn> action = ArgumentCaptor.forClass(DriverActionEn.class);
        verify(actions).save(action.capture());
        assertThat(action.getValue().getActionId()).isEqualTo("evt-1");
        assertThat(action.getValue().getType()).isEqualTo("TRIP_STARTED");
        assertThat(action.getValue().getTripId()).isEqualTo(trip.getId());
        assertThat(action.getValue().getResult()).isNull();

        clock.advance(Duration.ofMinutes(5));
        send("TRIP_STARTED", Map.of());
        assertThat(trip.getStartedAt()).as("second start is a no-op").isEqualTo(NOW);
        verify(documents, times(1)).setStatus(any(), any(), any());
    }

    @Test
    void startWithoutOdometerKeepsTheVehicleOdometer() {
        send("TRIP_STARTED", Map.of("odometer", "n/a"));
        assertThat(trip.getStartOdometer()).isNull();
        assertThat(vehicle.getOdometerKm()).isEqualTo(120_000);
    }

    @Test
    void stopActionsRequireAStartedTrip() {
        for (String type : List.of("STOP_ARRIVED", "HU_SCANNED", "SEAL_RECORDED", "PICKUP_PARTIAL", "PICKUP_FINISHED",
                "SEAL_CHECKED", "SEAL_MISMATCH", "DELIVERY_FAILED", "POD_DAMAGE_ADDED", "DELIVERED")) {
            assertThatThrownBy(() -> at(pickup, type, "sscc", "1")).as(type)
                    .satisfies(e -> assertThat(code(e)).isEqualTo("TRIP_NOT_STARTED"));
        }
        assertThatThrownBy(() -> send("TRIP_FINISHED", Map.of()))
                .satisfies(e -> assertThat(code(e)).isEqualTo("TRIP_NOT_STARTED"));
        verify(actions, never()).save(any());
    }

    @Test
    void unknownEventAndUnknownStopAreRejected() {
        start();
        assertThatThrownBy(() -> send("TELEPORTED", Map.of()))
                .satisfies(e -> assertThat(code(e)).isEqualTo("DRIVER_EVENT_UNKNOWN"));
        assertThatThrownBy(() -> send("STOP_ARRIVED", Map.of("stopId", UUID.randomUUID().toString())))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
    }

    @Test
    void replayedActionReturnsTheStoredResultWithoutApplyingItAgain() {
        start();
        DriverActionEn done = new DriverActionEn();
        done.setActionId("evt-replay");
        done.setTripId(trip.getId());
        done.setResult(json.write(new DriverScanResult(false, null, "HU_UNKNOWN", "123", null)));
        when(actions.findById("evt-replay")).thenReturn(Optional.of(done));

        DriverEventResult r = service.handle(SCOPE, null, null, new DriverEvent("evt-replay", "STOP_ARRIVED", null,
                Map.of("stopId", pickup.getId().toString()), null));

        assertThat(r.scan().code()).isEqualTo("HU_UNKNOWN");
        assertThat(pickup.getArrivedAt()).isNull();
        verify(actions, times(1)).save(any());
    }

    @Test
    void anActionIdOfAnotherTripNeitherLeaksItsResultNorSwallowsTheEvent() {
        start();
        Map<String, DriverActionEn> stored = new java.util.HashMap<>();
        when(actions.findById(anyString())).thenAnswer(inv -> Optional.ofNullable(stored.get((String) inv.getArgument(0))));
        when(actions.save(any())).thenAnswer(inv -> {
            DriverActionEn saved = inv.getArgument(0);
            assertThat(stored).as("the other trip's action is not overwritten").doesNotContainKey(saved.getActionId());
            stored.put(saved.getActionId(), saved);
            return saved;
        });
        DriverActionEn foreign = new DriverActionEn();
        foreign.setActionId("evt-shared");
        foreign.setTripId(UUID.randomUUID());
        foreign.setResult(json.write(new DriverScanResult(false, null, "HU_LOCKED", "secret", null)));
        stored.put("evt-shared", foreign);
        DriverEvent event = new DriverEvent("evt-shared", "STOP_ARRIVED", null, Map.of("stopId", pickup.getId().toString()), null);

        assertThat(service.handle(SCOPE, null, null, event).scan()).isNull();
        assertThat(pickup.getArrivedAt()).as("the event is applied").isEqualTo(NOW);

        pickup.setArrivedAt(null);
        assertThat(service.handle(SCOPE, null, "TR-0501", event).scan()).isNull();
        assertThat(pickup.getArrivedAt()).as("a replay within the trip is not applied again").isNull();
        assertThat(stored).hasSize(2);
    }

    /** The offline queue may repeat the last event of a finished trip when the next trip of the day is the current one. */
    @Test
    void aReplayWithoutATripReferenceStaysOnTheTripOfItsFirstDelivery() {
        TripEn earlier = new TripEn();
        earlier.setId(UUID.randomUUID());
        earlier.setNumber("TR-0500");
        earlier.setCarrierCompanyId(CARRIER);
        earlier.setDriverId(driver.getId());
        earlier.setTripDate(TODAY);
        earlier.setStatus(TripStatus.COMPLETED);
        earlier.setVehicleTypeCode(truck.getCode());
        earlier.setPlannedCost(BigDecimal.ZERO);
        when(trips.findById(earlier.getId())).thenReturn(Optional.of(earlier));
        DriverActionEn done = new DriverActionEn();
        done.setActionId("evt-1");
        done.setTripId(earlier.getId());
        when(actions.findById("evt-1")).thenReturn(Optional.of(done));

        DriverEventResult r = service.handle(SCOPE, null, null, new DriverEvent("evt-1", "TRIP_STARTED", null, Map.of(), null));

        assertThat(r.trip().number()).isEqualTo("TR-0500");
        assertThat(trip.getStatus()).as("the next trip is not started").isEqualTo(TripStatus.APPROVED);
        verify(actions, never()).save(any());
    }

    // ------------------------------------------------------------------------------------------- pickup

    @Test
    void aUnitOfAnotherTripAnswersLikeAnUnknownCodeWhateverItsState() {
        start();
        ShipmentEn elsewhere = shipment("DST/2026/11/0777");
        unit(elsewhere, "359012340000000777");
        HandlingUnitEn foreign = units.getLast();
        for (boolean locked : new boolean[]{false, true}) {
            foreign.setLocked(locked);
            for (String code : List.of("359012340000000777", "00359012340000000777")) {
                DriverScanResult known = at(pickup, "HU_SCANNED", "sscc", code).scan();
                assertThat(known).isEqualTo(new DriverScanResult(false, null, "HU_UNKNOWN", code, null));
            }
        }
        assertThat(json.strings(pickup.getForeignScans())).containsExactly("359012340000000777", "00359012340000000777");
    }

    @Test
    void arrivalIsRecordedOnce() {
        start();
        at(pickup, "STOP_ARRIVED");
        clock.advance(Duration.ofMinutes(10));
        at(pickup, "STOP_ARRIVED");
        assertThat(pickup.getArrivedAt()).isEqualTo(NOW);
    }

    @Test
    void scanningClassifiesTheUnit() {
        start();
        DriverScanResult ok = at(pickup, "HU_SCANNED", "sscc", "00359012340000000017").scan();
        assertThat(ok.ok()).isTrue();
        assertThat(ok.unit().scanned()).isTrue();
        assertThat(ok.unit().forStop()).isEqualTo(2);
        assertThat(json.strings(pickup.getScanned())).containsExactly("359012340000000017");
        ArgumentCaptor<DriverActionEn> action = ArgumentCaptor.forClass(DriverActionEn.class);
        verify(actions, times(2)).save(action.capture());
        assertThat(action.getValue().getResult()).contains("\"ok\":true");

        assertThat(at(pickup, "HU_SCANNED", "sscc", "359012340000000017").scan().code()).isEqualTo("HU_DUPLICATE");

        DriverScanResult wrong = at(deliveryA, "HU_SCANNED", "sscc", "359012340000000031").scan();
        assertThat(wrong.code()).isEqualTo("HU_WRONG_STOP");
        assertThat(wrong.stop()).isEqualTo(3);

        DriverScanResult unknown = at(pickup, "HU_SCANNED", "sscc", "999").scan();
        assertThat(unknown.code()).isEqualTo("HU_UNKNOWN");
        at(pickup, "HU_SCANNED", "sscc", "999");
        assertThat(json.strings(pickup.getForeignScans())).as("recorded once").containsExactly("999");

        units.get(2).setLocked(true);
        assertThat(at(pickup, "HU_SCANNED", "sscc", "359012340000000031").scan().code()).isEqualTo("HU_LOCKED");
        DriverDtos.DriverStop view = at(pickup, "STOP_ARRIVED").trip().stops().getFirst();
        assertThat(view.units().get(2).locked()).isTrue();
        assertThat(view.foreignScans()).containsExactly("999");
    }

    @Test
    void lockedUnitIsFoundByItsLongCodeToo() {
        start();
        units.get(0).setSscc("00359012340000000017");
        units.get(0).setLocked(true);
        assertThat(at(pickup, "HU_SCANNED", "sscc", "359012340000000017").scan().code()).isEqualTo("HU_LOCKED");
    }

    @Test
    void finishingAPickupNeedsTheSealOnATruckAndAllUnitsOrAPartialReport() {
        start();
        assertThatThrownBy(() -> at(pickup, "PICKUP_FINISHED"))
                .satisfies(e -> assertThat(code(e)).isEqualTo("SEAL_REQUIRED"));

        at(pickup, "SEAL_RECORDED", "number", " PL-778 ", "photos", 2);
        assertThat(pickup.getSealNumber()).isEqualTo("PL-778");
        assertThat(pickup.getSealPhotos()).isEqualTo(2);
        assertThat(pickup.getSealRecordedAt()).isEqualTo(NOW);

        at(pickup, "HU_SCANNED", "sscc", "359012340000000017");
        at(pickup, "HU_SCANNED", "sscc", "359012340000000024");
        assertThatThrownBy(() -> at(pickup, "PICKUP_FINISHED"))
                .satisfies(e -> {
                    assertThat(code(e)).isEqualTo("HU_MISSING");
                    assertThat(e.getMessage()).contains("\"count\":1");
                });

        at(pickup, "PICKUP_PARTIAL", "reason", "DAMAGED", "comment", "paleta zgnieciona");
        DriverDtos.PartialPickup partial = json.read(pickup.getPartialPickup(), DriverDtos.PartialPickup.class);
        assertThat(partial.reason()).isEqualTo("DAMAGED");
        assertThat(partial.missing()).containsExactly("359012340000000031");

        clock.advance(Duration.ofMinutes(20));
        DriverEventResult r = at(pickup, "PICKUP_FINISHED");

        Instant done = NOW.plus(Duration.ofMinutes(20));
        assertThat(pickup.getStatus()).isEqualTo(StopStatus.PICKED_UP);
        assertThat(pickup.getArrivedAt()).isEqualTo(done);
        assertThat(pickup.getCompletedAt()).isEqualTo(done);
        assertThat(pickup.getActual()).isEqualTo("09:20");
        assertThat(a.getStatus()).isEqualTo(ShipmentStatus.PICKED_UP);
        assertThat(a.getPickedUpAt()).isEqualTo(done);
        assertThat(b.getStatus()).isEqualTo(ShipmentStatus.PICKED_UP);
        assertThat(shipmentEvent("ShipmentPickedUp", a)).containsEntry("partial", false)
                .containsEntry("tripNumber", "TR-0501").containsEntry("sealNumber", "PL-778")
                .containsEntry("handlingUnits", List.of("359012340000000017", "359012340000000024"));
        assertThat(shipmentEvent("ShipmentPickedUp", b)).containsEntry("partial", true)
                .containsEntry("missingHu", List.of("359012340000000031"));
        verify(documents).issue(trip, DocumentKind.WZ, pickup, a.getId(), DocumentStatus.APPROVED);
        verify(documents).issue(trip, DocumentKind.WZ, pickup, b.getId(), DocumentStatus.APPROVED);
        DriverDtos.DriverStop view = r.trip().stops().getFirst();
        assertThat(view.status()).isEqualTo("done");
        assertThat(view.seal().number()).isEqualTo("PL-778");
        assertThat(view.partial().missing()).hasSize(1);
        assertThat(r.trip().stops().get(1).status()).isEqualTo("current");

        at(pickup, "PICKUP_FINISHED");
        verify(documents, times(2)).issue(any(), any(), any(), any(), any());
    }

    @Test
    void pickupOfAVanNeedsNoSealAndSkipsShipmentsNoLongerPlanned() {
        VehicleTypeEn van = TestTypes.van();
        when(types.findById(van.getCode())).thenReturn(Optional.of(van));
        trip.setVehicleTypeCode(van.getCode());
        b.setStatus(ShipmentStatus.CANCELLED);
        start();
        units.forEach(u -> at(pickup, "HU_SCANNED", "sscc", u.getSscc()));

        at(pickup, "PICKUP_FINISHED");

        assertThat(pickup.getStatus()).isEqualTo(StopStatus.PICKED_UP);
        assertThat(a.getStatus()).isEqualTo(ShipmentStatus.PICKED_UP);
        assertThat(b.getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
        verify(events, never()).shipmentEvent(eq("ShipmentPickedUp"), eq(b), any());
    }

    // ------------------------------------------------------------------------------------------- delivery

    void pickedUp() {
        start();
        a.setStatus(ShipmentStatus.PICKED_UP);
        b.setStatus(ShipmentStatus.PICKED_UP);
        pickup.setStatus(StopStatus.PICKED_UP);
    }

    @Test
    void sealCheckRecordsTheResultAndReportsAMismatch() {
        pickedUp();
        at(deliveryA, "SEAL_CHECKED");
        assertThat(deliveryA.getSealCheck()).isEqualTo("ok");
        verify(events, never()).shipmentEvent(eq("SealMismatchDetected"), any(), any());

        at(deliveryA, "SEAL_MISMATCH", "number", "PL-999", "comment", "inna plomba", "photos", 1);
        assertThat(deliveryA.getSealCheck()).isEqualTo("mismatch");
        assertThat(shipmentEvent("SealMismatchDetected", a)).containsEntry("expectedSeal", "PL-778")
                .containsEntry("foundSeal", "PL-999").containsEntry("comment", "inna plomba").containsEntry("photos", 1);
    }

    @Test
    void deliveryNeedsTheSignerAndReportsShortagesOfTheDamages() {
        pickedUp();
        at(deliveryA, "POD_DAMAGE_ADDED", "damage", Map.of("sscc", "359012340000000017", "label", "Rękawice",
                "kind", "DAMAGED_GOODS", "quantity", 3, "photos", 1));
        at(deliveryA, "POD_DAMAGE_ADDED", "damage", Map.of("sscc", "359012340000000024", "offerId", "o-explicit",
                "kind", "MISSING"));
        at(deliveryA, "POD_DAMAGE_ADDED", "damage", Map.of("sscc", "359012340000000024"));
        assertThat(json.tree(deliveryA.getDamages()).size()).isEqualTo(3);
        assertThat(json.tree(deliveryA.getDamages()).path(2).path("kind").asString()).isEqualTo("DAMAGED_PACKAGING");
        assertThat(json.tree(deliveryA.getDamages()).path(2).path("quantity").asInt()).isEqualTo(1);

        assertThatThrownBy(() -> at(deliveryA, "DELIVERED", "signerName", "  "))
                .satisfies(e -> assertThat(code(e)).isEqualTo("POD_SIGNER_REQUIRED"));

        when(podPhotos.count(deliveryA.getId())).thenReturn(4);
        DriverEventResult r = at(deliveryA, "DELIVERED", "signerName", "Anna Nowak", "photos", 2);

        assertThat(deliveryA.getStatus()).isEqualTo(StopStatus.DELIVERED);
        assertThat(deliveryA.getArrivedAt()).isEqualTo(NOW);
        assertThat(a.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(a.getDeliveredAt()).isEqualTo(NOW);
        Map<String, Object> e = shipmentEvent("ShipmentDelivered", a);
        assertThat(e).containsEntry("receivedBy", "Anna Nowak").containsEntry("inFull", false)
                .containsEntry("withinWindow", true).containsEntry("deliveredAt", NOW);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> shortages = (List<Map<String, Object>>) e.get("shortages");
        assertThat(shortages).hasSize(2);
        assertThat(shortages.get(0)).containsEntry("offerId", "o-gloves").containsEntry("qty", 3)
                .containsEntry("kind", "DAMAGED_GOODS");
        assertThat(shortages.get(1)).containsEntry("offerId", "o-explicit").containsEntry("kind", "MISSING");
        verify(documents).issue(trip, DocumentKind.POD, deliveryA, a.getId(), DocumentStatus.SIGNED);
        DriverDtos.StopPod pod = r.trip().stops().get(1).pod();
        assertThat(pod.signerName()).isEqualTo("Anna Nowak");
        assertThat(pod.photos()).as("stored photos win over the queued count").isEqualTo(4);
        assertThat(r.trip().stops().get(1).damages()).hasSize(3);

        at(deliveryA, "DELIVERED", "signerName", "Anna Nowak");
        verify(events, times(1)).shipmentEvent(eq("ShipmentDelivered"), any(), any());
    }

    @Test
    void deliveryOutsideTheWindowWithoutDamagesIsInFullButLate() {
        pickedUp();
        service.setPodPhotos(null);
        clock.advance(Duration.ofHours(5));
        at(deliveryB, "DELIVERED", "signerName", "Kierownik");
        assertThat(shipmentEvent("ShipmentDelivered", b)).containsEntry("inFull", true).containsEntry("withinWindow", false);
        assertThat(json.read(deliveryB.getPod(), DriverDtos.StopPod.class).photos()).isZero();
    }

    @Test
    void failedDeliveryReturnsTheShipmentToThePoolOfTheNextWorkdayOnTheFirstAttempt() {
        pickedUp();
        DriverEventResult r = at(deliveryB, "DELIVERY_FAILED", "reason", "CLOSED", "comment", "zamknięte", "photos", 1);

        assertThat(deliveryB.getStatus()).isEqualTo(StopStatus.DELIVERY_FAILED);
        assertThat(deliveryB.getCompletedAt()).isEqualTo(NOW);
        assertThat(json.read(deliveryB.getFailure(), DriverDtos.StopFailure.class))
                .isEqualTo(new DriverDtos.StopFailure("CLOSED", "zamknięte", 1));
        assertThat(b.getAttempts()).isEqualTo(1);
        assertThat(b.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
        assertThat(b.getPoolDate()).as("Friday → Monday").isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(b.getTripId()).isNull();
        assertThat(shipmentEvent("ShipmentDeliveryFailed", b)).containsEntry("stage", "DELIVERY")
                .containsEntry("reason", "CLOSED").containsEntry("attempt", 1).containsEntry("willRetry", true);
        assertThat(r.trip().stops().get(2).status()).isEqualTo("failed");
        assertThat(r.trip().stops().get(2).failure().reason()).isEqualTo("CLOSED");

        at(deliveryB, "DELIVERY_FAILED");
        verify(events, times(1)).shipmentEvent(eq("ShipmentDeliveryFailed"), any(), any());
    }

    @Test
    void secondFailedAttemptIsFinalAndFailedPickupIsReportedAsPickupStage() {
        pickedUp();
        b.setAttempts(1);
        at(deliveryB, "DELIVERY_FAILED");
        assertThat(b.getStatus()).isEqualTo(ShipmentStatus.DELIVERY_FAILED);
        assertThat(b.getTripId()).isEqualTo(trip.getId());
        assertThat(shipmentEvent("ShipmentDeliveryFailed", b)).containsEntry("reason", "OTHER")
                .containsEntry("willRetry", false).containsEntry("attempt", 2);

        TripStopEn secondPickup = stop(4, StopKind.PICKUP, "Druga rampa", a);
        a.setStatus(ShipmentStatus.DELIVERED);
        at(secondPickup, "DELIVERY_FAILED");
        assertThat(secondPickup.getStatus()).isEqualTo(StopStatus.DELIVERY_FAILED);
        verify(events, never()).shipmentEvent(eq("ShipmentDeliveryFailed"), eq(a), any());
    }

    // ------------------------------------------------------------------------------------------- finish

    @Test
    void finishingNeedsEveryStopClosedThenCompletesTheTrip() {
        pickedUp();
        assertThatThrownBy(() -> send("TRIP_FINISHED", Map.of()))
                .satisfies(e -> {
                    assertThat(code(e)).isEqualTo("STOPS_OPEN");
                    assertThat(e.getMessage()).contains("[2,3]");
                });

        at(deliveryA, "DELIVERED", "signerName", "A");
        at(deliveryB, "DELIVERY_FAILED");
        docs.add(doc(DocumentKind.CMR, DocumentStatus.SIGNED, null));
        docs.add(doc(DocumentKind.LOAD_PLAN, DocumentStatus.DONE, null));
        docs.add(doc(DocumentKind.WZ, DocumentStatus.APPROVED, "Agro-Pol"));
        docs.add(doc(DocumentKind.POD, DocumentStatus.SIGNED, null));
        clock.advance(Duration.ofHours(6));

        DriverEventResult r = send("TRIP_FINISHED", Map.of("odometer", 120_380));

        assertThat(trip.getStatus()).isEqualTo(TripStatus.COMPLETED);
        assertThat(trip.getFinishedAt()).isEqualTo(NOW.plus(Duration.ofHours(6)));
        assertThat(trip.getEndOdometer()).isEqualTo(120_380);
        assertThat(trip.getActualKm()).isEqualTo(280.0);
        assertThat(trip.getActualDurationMin()).isEqualTo(360);
        assertThat(trip.getActualCost()).isEqualByComparingTo(
                com.marianciuc.nexifly.logistic.tariff.TariffCalculator.cost(truck, 280, 360));
        assertThat(vehicle.getStatus()).isEqualTo(VehicleStatus.AVAILABLE);
        assertThat(vehicle.getOdometerKm()).isEqualTo(120_380);
        verify(documents).setStatus(trip.getId(), DocumentKind.CMR, DocumentStatus.SIGNED);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(events).publish(eq("TripCompleted"), eq("Trip"), eq(trip.getId()), payload.capture());
        assertThat(payload.getValue()).containsEntry("actualKm", 280.0).containsEntry("plannedKm", 250.0)
                .containsEntry("stopsDone", 2L).containsEntry("stopsFailed", 1L)
                .containsEntry("plannedCost", LogisticsEventPublisher.money(new BigDecimal("1500.00")));

        assertThat(r.trip().status()).isEqualTo("FINISHED");
        assertThat(r.trip().odometer()).isEqualTo(120_380);
        assertThat(r.trip().documents()).extracting(DriverDtos.DriverDocument::kind).containsExactly("CMR", "LOAD_PLAN", "WZ");
        assertThat(r.trip().documents()).extracting(DriverDtos.DriverDocument::state).containsExactly("signed", "pdf", "signed");
        assertThat(r.trip().documents().get(2).detail()).isEqualTo("wydanie · Agro-Pol");
    }

    @Test
    void finishWithoutOdometerUsesThePlanAndAnUnsignedCmrStaysPdf() {
        trip.setStatus(TripStatus.IN_PROGRESS);
        stops.forEach(s -> s.setStatus(StopStatus.SKIPPED));
        docs.add(doc(DocumentKind.CMR, DocumentStatus.ISSUED, null));
        docs.add(doc(DocumentKind.WZ, DocumentStatus.APPROVED, null));
        when(vehicles.findById(vehicle.getId())).thenReturn(Optional.empty());

        DriverEventResult r = send("TRIP_FINISHED", Map.of());

        assertThat(trip.getActualKm()).isEqualTo(250.0);
        assertThat(trip.getActualDurationMin()).isEqualTo(480);
        assertThat(r.trip().odometer()).isZero();
        assertThat(r.trip().stops()).extracting(DriverDtos.DriverStop::status).containsOnly("done");
        assertThat(r.trip().documents().getFirst().state()).isEqualTo("pdf");
        assertThat(r.trip().documents().get(1).detail()).isEqualTo("wydanie · ");
    }

    TransportDocumentEn doc(DocumentKind kind, DocumentStatus status, String stopName) {
        TransportDocumentEn d = new TransportDocumentEn();
        d.setId(UUID.randomUUID());
        d.setNumber(kind + "/2026/11/0001");
        d.setKind(kind);
        d.setStatus(status);
        d.setStopName(stopName);
        d.setTripId(trip.getId());
        return d;
    }

    // ------------------------------------------------------------------------------------------- position

    @Test
    void positionIsRateLimitedAndOnlyForATripInProgress() {
        assertThatThrownBy(() -> service.position(SCOPE, null, new DriverDtos.PositionInput(53.4, 14.5, 60.0)))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));

        trip.setStatus(TripStatus.IN_PROGRESS);
        service.position(SCOPE, null, new DriverDtos.PositionInput(53.4, 14.5, 60.0));
        assertThat(vehicle.getLastLat()).isEqualTo(53.4);
        assertThat(vehicle.getLastLng()).isEqualTo(14.5);
        assertThat(vehicle.getLastSpeedKmh()).isEqualTo(60.0);
        assertThat(vehicle.getLastSignalAt()).isEqualTo(NOW);

        clock.advance(Duration.ofSeconds(5));
        assertThatThrownBy(() -> service.position(SCOPE, null, new DriverDtos.PositionInput(53.5, 14.6, null)))
                .satisfies(e -> {
                    assertThat(code(e)).isEqualTo("TOO_MANY_REQUESTS");
                    assertThat(((DomainException) e).getHttpStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                });
        assertThat(vehicle.getLastLat()).isEqualTo(53.4);

        clock.advance(Duration.ofSeconds(10));
        service.position(SCOPE, null, new DriverDtos.PositionInput(53.5, 14.6, null));
        assertThat(vehicle.getLastLat()).isEqualTo(53.5);

        when(vehicles.findById(vehicle.getId())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.position(SCOPE, null, new DriverDtos.PositionInput(1, 1, null)))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
    }

    @Test
    void unitsOfAStopWithoutShipmentsIsEmpty() {
        TripStopEn empty = stop(9, StopKind.DELIVERY, "Pusty");
        assertThat(service.unitsOf(empty, stops)).isEmpty();
    }
}
