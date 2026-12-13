package com.marianciuc.nexifly.logistic.ops;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.web.dto.TrackingDtos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Order tracking (DRW-101, T-LOG-05): parties only, own stops only, delay from the trip in progress. */
class TrackingServiceTest {

    /** Friday 2026-11-27, 09:00 Warsaw. */
    static final Instant NOW = Instant.parse("2026-11-27T08:00:00Z");
    static final LocalDate TODAY = LocalDate.of(2026, 11, 27);
    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID BUYER = UUID.randomUUID();
    static final UUID SELLER = UUID.randomUUID();

    final Json json = new Json(JsonMapper.builder().build());
    final ShipmentRepository shipments = mock(ShipmentRepository.class);
    final TripRepository trips = mock(TripRepository.class);
    final TripStopRepository stops = mock(TripStopRepository.class);
    final VehicleRepository vehicles = mock(VehicleRepository.class);
    final TrackingService service = new TrackingService(shipments, trips, stops, vehicles,
            new LogisticsProperties(CARRIER, null, null, null, null, null), json, new MutableClock(NOW));

    final UUID orderId = UUID.randomUUID();
    final ShipmentEn s = new ShipmentEn();
    final TripEn trip = new TripEn();
    final VehicleEn vehicle = new VehicleEn();

    @BeforeEach
    void setUp() {
        s.setCarrierCompanyId(CARRIER);
        s.setId(UUID.randomUUID());
        s.setNumber("DST/2026/11/0042");
        s.setOrderId(orderId);
        s.setBuyerCompanyId(BUYER);
        s.setSellerCompanyId(SELLER);
        s.setStatus(ShipmentStatus.READY_FOR_PLANNING);
        s.setSenderName("Agro-Pol");
        s.setReceiverName("Bałtyk");
        s.setDropoffCity("Gdańsk");
        s.setPickupLat(53.43);
        s.setPickupLng(14.55);
        s.setDropoffLat(54.35);
        s.setDropoffLng(18.65);
        s.setWindowFrom(NOW.plus(Duration.ofHours(2)));
        s.setWindowTo(NOW.plus(Duration.ofHours(4)));
        s.setCreatedAt(NOW.minusSeconds(60));
        ShipmentEn older = new ShipmentEn();
        older.setId(UUID.randomUUID());
        older.setBuyerCompanyId(BUYER);
        older.setCarrierCompanyId(CARRIER);
        older.setStatus(ShipmentStatus.DELIVERED);
        older.setCreatedAt(NOW.minusSeconds(3600));
        ShipmentEn cancelled = new ShipmentEn();
        cancelled.setBuyerCompanyId(BUYER);
        cancelled.setStatus(ShipmentStatus.CANCELLED);
        cancelled.setCreatedAt(NOW);
        when(shipments.findByOrderIdOrderByCreatedAt(orderId)).thenReturn(List.of(older, s, cancelled));

        trip.setId(UUID.randomUUID());
        trip.setNumber("TR-0800");
        trip.setPlate("ZS 800AA");
        trip.setTripDate(TODAY);
        trip.setVehicleId(UUID.randomUUID());
        vehicle.setLastLat(53.9);
        vehicle.setLastLng(16.0);
        when(trips.findById(trip.getId())).thenReturn(Optional.of(trip));
        when(vehicles.findById(trip.getVehicleId())).thenReturn(Optional.of(vehicle));
        as(BUYER);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    static void as(UUID company) {
        SecurityContextHolder.getContext().setAuthentication(
                TestJwts.authentication(UUID.randomUUID(), company, Set.of("BUYER"), Set.of()));
    }

    TripStopEn stop(int seq, StopKind kind, StopStatus status, String eta, String place, ShipmentEn... served) {
        TripStopEn st = new TripStopEn();
        st.setId(UUID.randomUUID());
        st.setSeq(seq);
        st.setKind(kind);
        st.setStatus(status);
        st.setEta(eta);
        st.setPlace(place);
        st.setShipmentIds(json.write(java.util.Arrays.stream(served).map(x -> x.getId().toString()).toList()));
        return st;
    }

    @Test
    void unplannedShipmentIsShownFromThePickupWithTheWindowAsEta() {
        TrackingDtos.ShipmentTracking t = service.tracking(orderId);

        assertThat(t.shipmentNumber()).isEqualTo("DST/2026/11/0042");
        assertThat(t.tripNumber()).isEmpty();
        assertThat(t.vehicle()).isEmpty();
        assertThat(t.eta()).isEqualTo(s.getWindowFrom().toString());
        assertThat(t.delay()).isNull();
        assertThat(t.vehiclePosition()).isEqualTo(new TrackingDtos.LatLng(53.43, 14.55));
        assertThat(t.path()).containsExactly(new TrackingDtos.LatLng(53.43, 14.55), new TrackingDtos.LatLng(54.35, 18.65));
        assertThat(t.stops()).hasSize(2);
        assertThat(t.stops().get(0).name()).isEqualTo("Agro-Pol");
        assertThat(t.stops().get(0).time()).isEqualTo(s.getWindowFrom().toString());
        assertThat(t.stops().get(0).done()).isFalse();
        assertThat(t.stops().get(1).name()).isEqualTo("Bałtyk · Gdańsk");
        assertThat(t.stops().get(1).delayMinutes()).isNull();
    }

    @Test
    void tripInProgressShowsTheVehicleAndTheDelayOnlyWithOwnStops() {
        trip.setStatus(TripStatus.IN_PROGRESS);
        ShipmentEn other = new ShipmentEn();
        other.setId(UUID.randomUUID());
        s.setTripId(trip.getId());
        s.setStatus(ShipmentStatus.PICKED_UP);
        s.setPickedUpAt(NOW.minus(Duration.ofHours(2)));
        s.setDeliveryEta(NOW.plus(Duration.ofMinutes(210)));
        when(stops.findByTripIdOrderBySeq(trip.getId())).thenReturn(List.of(
                stop(1, StopKind.PICKUP, StopStatus.PICKED_UP, "07:00", "Szczecin", s, other),
                stop(2, StopKind.DELIVERY, StopStatus.PENDING, "08:00", null, other),
                stop(3, StopKind.DELIVERY, StopStatus.PENDING, "12:30", null, s)));

        TrackingDtos.ShipmentTracking t = service.tracking(orderId);

        assertThat(t.tripNumber()).isEqualTo("TR-0800");
        assertThat(t.vehicle()).isEqualTo("ZS 800AA");
        Instant eta = NOW.plus(Duration.ofMinutes(210 + 60));
        assertThat(t.eta()).as("planned ETA + 60 min behind the next stop").isEqualTo(eta.toString());
        assertThat(t.delay()).isEqualTo(new TrackingDtos.Delay(eta.toString(), eta.plus(Duration.ofMinutes(60)).toString(),
                s.getWindowFrom().toString(), s.getWindowTo().toString(), "ruch drogowy"));
        assertThat(t.vehiclePosition()).isEqualTo(new TrackingDtos.LatLng(53.9, 16.0));
        assertThat(t.path()).hasSize(3);
        assertThat(t.stops().get(0).name()).isEqualTo("Agro-Pol · Szczecin");
        assertThat(t.stops().get(0).done()).isTrue();
        assertThat(t.stops().get(0).time()).isEqualTo(s.getPickedUpAt().toString());
        assertThat(t.stops().get(1).delayMinutes()).isEqualTo(60);
        assertThat(t.stops().get(1).done()).isFalse();
    }

    @Test
    void approvedTripWithoutGpsShowsThePlannedEtaFromThePickup() {
        trip.setStatus(TripStatus.APPROVED);
        s.setTripId(trip.getId());
        s.setStatus(ShipmentStatus.PLANNED);
        s.setPickupEta(NOW.plus(Duration.ofHours(1)));
        s.setDeliveryEta(NOW.plus(Duration.ofHours(3)));
        s.setDropoffCity("");
        when(stops.findByTripIdOrderBySeq(trip.getId())).thenReturn(List.of());

        TrackingDtos.ShipmentTracking t = service.tracking(orderId);

        assertThat(t.eta()).isEqualTo(NOW.plus(Duration.ofHours(3)).toString());
        assertThat(t.delay()).isNull();
        assertThat(t.vehiclePosition()).as("GPS only while in progress").isEqualTo(new TrackingDtos.LatLng(53.43, 14.55));
        assertThat(t.stops().get(0).time()).isEqualTo(NOW.plus(Duration.ofHours(1)).toString());
        assertThat(t.stops().get(1).name()).isEqualTo("Bałtyk");
    }

    @Test
    void deliveredShipmentShowsTheActualDeliveryAtTheDestination() {
        trip.setStatus(TripStatus.COMPLETED);
        s.setTripId(trip.getId());
        s.setStatus(ShipmentStatus.DELIVERED);
        s.setPickedUpAt(NOW.minus(Duration.ofHours(5)));
        TripStopEn delivered = stop(2, StopKind.DELIVERY, StopStatus.DELIVERED, "08:00", null, s);
        delivered.setCompletedAt(NOW.plus(Duration.ofHours(5)));
        when(stops.findByTripIdOrderBySeq(trip.getId())).thenReturn(List.of(delivered));
        when(vehicles.findById(trip.getVehicleId())).thenReturn(Optional.empty());

        TrackingDtos.ShipmentTracking t = service.tracking(orderId);

        assertThat(t.eta()).isEqualTo(NOW.plus(Duration.ofHours(5)).toString());
        assertThat(t.delay()).as("late delivery is reported").isNotNull();
        assertThat(t.vehiclePosition()).isEqualTo(new TrackingDtos.LatLng(54.35, 18.65));
        assertThat(t.path()).hasSize(2);
        assertThat(t.stops().get(1).done()).isTrue();
    }

    @Test
    void onlyTheOrderPartiesAndTheCarrierSeeTheTracking() {
        as(SELLER);
        assertThat(service.tracking(orderId).shipmentNumber()).isEqualTo("DST/2026/11/0042");
        as(CARRIER);
        assertThat(service.tracking(orderId).shipmentNumber()).isEqualTo("DST/2026/11/0042");
        as(UUID.randomUUID());
        assertThatThrownBy(() -> service.tracking(orderId))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("NOT_FOUND"));
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> service.tracking(orderId))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("AUTH_REQUIRED"));
    }
}
