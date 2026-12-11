package com.marianciuc.nexifly.logistic.trip;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.carrier.FleetAudit;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.DockSlotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DockSlotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.routing.RoutingService;
import com.marianciuc.nexifly.logistic.tariff.TariffCalculator;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos.ConstraintViolation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Stop list edits: detaching a shipment (DLG-410 replan, CancelShipments) and re-timing a sequence (DLG-404). */
class TripEditingTest {

    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    final Json json = new Json(JsonMapper.builder().build());
    final TripRepository trips = mock(TripRepository.class);
    final TripStopRepository stopRepo = mock(TripStopRepository.class);
    final ShipmentRepository shipmentRepo = mock(ShipmentRepository.class);
    final DockSlotRepository dockSlots = mock(DockSlotRepository.class);
    final DepotRepository depots = mock(DepotRepository.class);
    final VehicleTypeRepository types = mock(VehicleTypeRepository.class);
    final TripEditing editing = withAudit(new TripEditing(trips, stopRepo, shipmentRepo, dockSlots, depots, types,
            RoutingService.fallbackOnly(), json));

    private static TripEditing withAudit(TripEditing created) {
        created.setAudit(mock(FleetAudit.class));
        return created;
    }

    final VehicleTypeEn van = TestTypes.van();
    final TripEn trip = new TripEn();
    final List<TripStopEn> stops = new ArrayList<>();
    final List<ShipmentEn> shipments = new ArrayList<>();
    ShipmentEn a;
    ShipmentEn b;
    TripStopEn pickup;
    TripStopEn deliveryA;
    TripStopEn deliveryB;

    @BeforeEach
    void setUp() {
        when(types.findById(van.getCode())).thenReturn(Optional.of(van));
        DepotEn depot = new DepotEn();
        depot.setCode("SZZ");
        depot.setLat(53.40);
        depot.setLng(14.50);
        when(depots.findByCarrierCompanyIdAndCode(CARRIER, "SZZ")).thenReturn(Optional.of(depot));

        trip.setId(UUID.randomUUID());
        trip.setNumber("TR-0700");
        trip.setCarrierCompanyId(CARRIER);
        trip.setTripDate(LocalDate.of(2026, 11, 30));
        trip.setStatus(TripStatus.APPROVED);
        trip.setVehicleTypeCode(van.getCode());
        trip.setDepotCode("SZZ");
        trip.setStartTime("06:00");
        when(trips.findById(trip.getId())).thenReturn(Optional.of(trip));
        when(stopRepo.findByTripIdOrderBySeq(trip.getId())).thenAnswer(inv -> new ArrayList<>(stops));
        when(shipmentRepo.findById(any())).thenAnswer(inv ->
                shipments.stream().filter(s -> s.getId().equals(inv.getArgument(0))).findFirst());
        when(shipmentRepo.findByIdIn(any())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return shipments.stream().filter(s -> ids.contains(s.getId())).toList();
        });

        a = shipment(2, 400);
        b = shipment(1, 150);
        pickup = stop(1, StopKind.PICKUP, 53.43, 14.55, "07:00", "16:00", a, b);
        pickup.setPallets(3);
        pickup.setWeightKg(550);
        deliveryA = stop(2, StopKind.DELIVERY, 53.55, 14.57, "08:00", "18:00", a);
        deliveryB = stop(3, StopKind.DELIVERY, 53.34, 15.05, "08:00", "18:00", b);
    }

    ShipmentEn shipment(int hu, double kg) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber("DST/" + shipments.size());
        s.setHuCount(hu);
        s.setWeightKg(kg);
        shipments.add(s);
        return s;
    }

    TripStopEn stop(int seq, StopKind kind, double lat, double lng, String from, String to, ShipmentEn... served) {
        TripStopEn st = new TripStopEn();
        st.setId(UUID.randomUUID());
        st.setTripId(trip.getId());
        st.setSeq(seq);
        st.setKind(kind);
        st.setCompany("C" + seq);
        st.setLat(lat);
        st.setLng(lng);
        st.setWindowFrom(from);
        st.setWindowTo(to);
        st.setPallets(served.length);
        st.setShipmentIds(json.write(java.util.Arrays.stream(served).map(s -> s.getId().toString()).toList()));
        stops.add(st);
        return st;
    }

    @Test
    void detachingFromAPlannedTripDropsEmptyStopsAndTheirDockSlotsThenRetimes() {
        DockSlotEn slotOfB = new DockSlotEn();
        slotOfB.setStopId(deliveryB.getId());
        DockSlotEn other = new DockSlotEn();
        other.setStopId(pickup.getId());
        when(dockSlots.findByTripId(trip.getId())).thenReturn(List.of(slotOfB, other));

        editing.detachShipment(trip.getId(), b.getId());

        assertThat(json.strings(pickup.getShipmentIds())).containsExactly(a.getId().toString());
        assertThat(pickup.getPallets()).isEqualTo(2);
        assertThat(pickup.getWeightKg()).isEqualTo(400);
        verify(stopRepo).delete(deliveryB);
        verify(dockSlots).delete(slotOfB);
        verify(dockSlots, never()).delete(other);
        verify(stopRepo).flush();
        assertThat(pickup.getSeq()).isEqualTo(1);
        assertThat(deliveryA.getSeq()).isEqualTo(2);
        assertThat(trip.getStatus()).isEqualTo(TripStatus.APPROVED);
        assertThat(trip.getPlannedKm()).as("re-timed over the remaining stops").isGreaterThan(0);
        assertThat(pickup.getEta()).isNotNull();
        assertThat(deliveryA.getEta()).isNotNull();
    }

    @Test
    void detachingTheLastDeliveryCancelsAPlannedTrip() {
        stops.remove(deliveryB);
        pickup.setShipmentIds(json.write(List.of(a.getId().toString())));
        when(dockSlots.findByTripId(trip.getId())).thenReturn(List.of());

        editing.detachShipment(trip.getId(), a.getId());

        assertThat(trip.getStatus()).isEqualTo(TripStatus.CANCELLED);
        verify(stopRepo).delete(pickup);
        verify(stopRepo).delete(deliveryA);
    }

    @Test
    void detachingFromAStartedTripSkipsTheEmptyStopsWithoutRetiming() {
        trip.setStatus(TripStatus.IN_PROGRESS);
        trip.setPlannedKm(123.4);
        pickup.setWeightKg(100);
        pickup.setPallets(1);

        editing.detachShipment(trip.getId(), b.getId());

        assertThat(deliveryB.getStatus()).isEqualTo(StopStatus.SKIPPED);
        assertThat(deliveryA.getStatus()).isEqualTo(StopStatus.PENDING);
        assertThat(pickup.getWeightKg()).as("never negative").isZero();
        assertThat(pickup.getPallets()).isZero();
        assertThat(trip.getPlannedKm()).isEqualTo(123.4);
        verify(stopRepo, never()).delete(any());
        verifyNoInteractions(dockSlots);
    }

    @Test
    void detachingFromAnUnknownTripOrAnUnknownShipmentIsHarmless() {
        editing.detachShipment(UUID.randomUUID(), a.getId());
        verifyNoInteractions(stopRepo);

        trip.setStatus(TripStatus.COMPLETED);
        UUID ghost = UUID.randomUUID();
        deliveryB.setShipmentIds(json.write(List.of(b.getId().toString(), ghost.toString())));
        editing.detachShipment(trip.getId(), ghost);
        assertThat(json.strings(deliveryB.getShipmentIds())).containsExactly(b.getId().toString());
        assertThat(deliveryB.getPallets()).isEqualTo(1);
    }

    @Test
    void retimeComputesLegsEtasKmAndCostIncludingCrewExtras() {
        trip.setCrewExtraCost(new BigDecimal("180.00"));
        List<TripStopEn> ordered = List.of(pickup, deliveryA, deliveryB);

        Optional<ConstraintViolation> violation = editing.retime(trip, ordered, true);

        assertThat(violation).isEmpty();
        assertThat(pickup.getLegKm()).isGreaterThan(0);
        assertThat(pickup.getLegMinutes()).isPositive();
        assertThat(pickup.getEta()).as("waits for the 07:00 window").isEqualTo("07:00");
        assertThat(trip.getStartTime()).as("leaves later instead of idling").isNotEqualTo("06:00");
        assertThat(deliveryA.getEta()).isGreaterThan(pickup.getEta());
        assertThat(deliveryB.getEta()).isGreaterThan(deliveryA.getEta());
        double legs = ordered.stream().mapToDouble(TripStopEn::getLegKm).sum();
        assertThat(trip.getPlannedKm()).isGreaterThan(legs);
        BigDecimal withCrew = trip.getPlannedCost();
        assertThat(trip.getPlannedDurationMin()).isPositive();
        trip.setCrewExtraCost(null);
        editing.retime(trip, ordered, false);
        assertThat(withCrew.subtract(trip.getPlannedCost())).as("crew extras stay part of the cost")
                .isEqualByComparingTo("180.00");
        assertThat(trip.getPlannedCost()).isGreaterThan(van.getFixedCost());
    }

    @Test
    void strictRetimeReportsDeliveryBeforePickupAndLateStopsWithoutApplying() {
        Optional<ConstraintViolation> beforePickup = editing.retime(trip, List.of(deliveryA, pickup, deliveryB), true);
        assertThat(beforePickup).isPresent();
        assertThat(beforePickup.get().position()).isEqualTo(1);
        assertThat(beforePickup.get().lateMin()).isZero();
        assertThat(pickup.getEta()).as("nothing applied").isNull();

        deliveryB.setWindowTo("06:10");
        Optional<ConstraintViolation> late = editing.retime(trip, List.of(pickup, deliveryA, deliveryB), true);
        assertThat(late).isPresent();
        assertThat(late.get().position()).isEqualTo(3);
        assertThat(late.get().lateMin()).isPositive();

        assertThat(editing.retime(trip, List.of(deliveryA, pickup, deliveryB), false)).as("lenient applies").isEmpty();
        assertThat(deliveryA.getEta()).isNotNull();
    }

    @Test
    void retimeWithoutDepotStartsFromTheFirstStop() {
        trip.setDepotCode("NONE");
        editing.retime(trip, List.of(pickup, deliveryA), false);
        assertThat(pickup.getLegKm()).isZero();
        assertThat(deliveryA.getLegKm()).isGreaterThan(0);
    }

    @Test
    void shipmentsOfAndSorted() {
        Map<String, ShipmentEn> byId = editing.shipmentsOf(List.of(pickup, deliveryA, deliveryB));
        assertThat(byId).containsOnlyKeys(a.getId().toString(), b.getId().toString());
        assertThat(TripEditing.sorted(List.of(deliveryB, pickup, deliveryA))).containsExactly(pickup, deliveryA, deliveryB);
    }

    @Test
    void constraintViolationExceptionCarriesTheViolation() {
        ConstraintViolation v = new ConstraintViolation(3, "C3", null, "C3", "18:20", "08:00", "18:00", 20);
        ConstraintViolationException e = new ConstraintViolationException(v);
        assertThat(e.getViolation()).isSameAs(v);
        assertThat(e.getMessage()).isEqualTo("Stop 3 late by 20 min");
    }
}
