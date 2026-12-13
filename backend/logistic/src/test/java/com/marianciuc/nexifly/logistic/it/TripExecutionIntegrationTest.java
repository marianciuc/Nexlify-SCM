package com.marianciuc.nexifly.logistic.it;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.domain.DockSlotEn;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DockSlotStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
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
import com.marianciuc.nexifly.logistic.domain.repo.DockSlotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TransportDocumentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.ops.DockService;
import com.marianciuc.nexifly.logistic.ops.DocumentService;
import com.marianciuc.nexifly.logistic.ops.TrackingService;
import com.marianciuc.nexifly.logistic.pod.PodPhotoStore;
import com.marianciuc.nexifly.logistic.trip.DriverService;
import com.marianciuc.nexifly.logistic.web.dto.DockDtos;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos.DriverEvent;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import com.marianciuc.nexifly.logistic.web.dto.TrackingDtos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Trip execution on PostgreSQL: the driver app state machine (start → pickup → delivery → finish) with its shipment
 * transitions, transport documents, PoD photos and outbox events; dock slots of an approved trip through the seller's
 * loading day; order tracking.
 */
@Tag("integration")
class TripExecutionIntegrationTest extends LogisticIntegrationTestBase {
    private static final CarrierScope SCOPE = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);

    @Autowired
    DriverService driverService;
    @Autowired
    DockService dockService;
    @Autowired
    DocumentService documentService;
    @Autowired
    TrackingService trackingService;
    @Autowired
    PodPhotoStore podPhotos;
    @Autowired
    TripRepository trips;
    @Autowired
    TripStopRepository stops;
    @Autowired
    ShipmentRepository shipments;
    @Autowired
    HandlingUnitRepository units;
    @Autowired
    VehicleRepository vehicles;
    @Autowired
    DriverRepository drivers;
    @Autowired
    DockSlotRepository dockSlots;
    @Autowired
    TransportDocumentRepository documents;
    @Autowired
    Json json;
    @Autowired
    Clock clock;

    final UUID seller = UUID.randomUUID();
    final UUID buyer = UUID.randomUUID();
    final UUID driverUser = UUID.randomUUID();
    final String tag = suffix();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    static void as(UUID user, UUID company, String role) {
        SecurityContextHolder.getContext().setAuthentication(
                TestJwts.authentication(user, company, Set.of(role), Set.of()));
    }

    // ------------------------------------------------------------------------------------------- fixture

    record World(TripEn trip, VehicleEn vehicle, ShipmentEn shipment, TripStopEn pickup, TripStopEn delivery,
                 List<String> ssccs) {
    }

    String sscc() {
        return "3590" + String.format("%014d", Math.abs(UUID.randomUUID().getLeastSignificantBits() % 100_000_000_000_000L));
    }

    World world(LocalDate date, TripStatus status) {
        return tx.execute(st -> {
            VehicleEn v = new VehicleEn();
            v.setId(UUID.randomUUID());
            v.setCarrierCompanyId(CARRIER);
            v.setPlate("IT " + tag);
            v.setSlug("it-" + tag.toLowerCase());
            v.setTypeCode("TRUCK_12T");
            v.setDescription("TRUCK 12 t");
            v.setDepotCode("SZZ");
            v.setOdometerKm(100_000);
            vehicles.save(v);

            DriverEn d = new DriverEn();
            d.setId(UUID.randomUUID());
            d.setSlug("drv-it-" + tag.toLowerCase());
            d.setCarrierCompanyId(CARRIER);
            d.setUserId(driverUser);
            d.setName("Kierowca " + tag);
            d.setPhone("600000000");
            d.setEmail("it-" + tag.toLowerCase() + "@nexlify.pl");
            d.setDepotCode("SZZ");
            d.setStatus(DriverStatus.ACTIVE);
            drivers.save(d);

            TripEn t = new TripEn();
            t.setId(UUID.randomUUID());
            t.setNumber("IT-" + tag);
            t.setCarrierCompanyId(CARRIER);
            t.setRunId(null);
            t.setTripDate(date);
            t.setStatus(status);
            t.setVehicleId(v.getId());
            t.setPlate(v.getPlate());
            t.setVehicleTypeCode("TRUCK_12T");
            t.setVehicleDescription("TRUCK 12 t");
            t.setDriverId(d.getId());
            t.setDriverName(d.getName());
            t.setDepotCode("SZZ");
            t.setPlannedKm(220);
            t.setPlannedDurationMin(420);
            t.setPlannedCost(new BigDecimal("1200.00"));
            t.setPlannedSeal("PL-" + tag);
            trips.save(t);

            ShipmentEn s = new ShipmentEn();
            s.setId(UUID.randomUUID());
            s.setNumber("DST/IT/" + tag);
            s.setOrderId(UUID.randomUUID());
            s.setOrderNumber("ZAM/IT/" + tag);
            s.setSellerCompanyId(seller);
            s.setBuyerCompanyId(buyer);
            s.setCarrierCompanyId(CARRIER);
            s.setSenderName("Agro-Pol");
            s.setReceiverName("Bałtyk");
            s.setDropoffCity("Gdańsk");
            s.setPickupLat(53.43);
            s.setPickupLng(14.55);
            s.setDropoffLat(54.35);
            s.setDropoffLng(18.65);
            Instant start = TimeSupport.at(date, "08:00");
            s.setWindowFrom(start);
            s.setWindowTo(start.plus(Duration.ofHours(10)));
            s.setPoolDate(date);
            s.setHuCount(2);
            s.setWeightKg(600);
            s.setStatus(ShipmentStatus.PLANNED);
            s.setTripId(t.getId());
            s.setDeliveryEta(start.plus(Duration.ofHours(4)));
            s.setLines(json.write(List.of(Map.of("offerId", "o-1", "name", "Folia stretch", "qty", 40))));
            shipments.save(s);

            List<String> ssccs = List.of(sscc(), sscc());
            for (int i = 0; i < ssccs.size(); i++) {
                HandlingUnitEn hu = new HandlingUnitEn();
                hu.setId(UUID.randomUUID());
                hu.setShipmentId(s.getId());
                hu.setSeq(i + 1);
                hu.setSscc(ssccs.get(i));
                hu.setKind(HuKind.EUR);
                hu.setLengthMm(1200);
                hu.setWidthMm(800);
                hu.setHeightMm(1400);
                hu.setWeightKg(300);
                units.save(hu);
            }
            TripStopEn p = stop(t, 1, StopKind.PICKUP, "Agro-Pol", "09:00", 53.43, 14.55, s);
            TripStopEn dl = stop(t, 2, StopKind.DELIVERY, "Bałtyk", "12:00", 54.35, 18.65, s);
            return new World(t, v, s, p, dl, ssccs);
        });
    }

    TripStopEn stop(TripEn t, int seq, StopKind kind, String company, String eta, double lat, double lng, ShipmentEn s) {
        TripStopEn st = new TripStopEn();
        st.setId(UUID.randomUUID());
        st.setTripId(t.getId());
        st.setSeq(seq);
        st.setKind(kind);
        st.setCompany(company);
        st.setWindowFrom("08:00");
        st.setWindowTo("18:00");
        st.setEta(eta);
        st.setPallets(2);
        st.setWeightKg(600);
        st.setLat(lat);
        st.setLng(lng);
        st.setShipmentIds(json.write(List.of(s.getId().toString())));
        return stops.save(st);
    }

    DriverDtos.DriverEventResult send(String id, String type, Map<String, Object> payload) {
        return driverService.handle(SCOPE, null, null, new DriverEvent(id, type, null, payload, null));
    }

    // ------------------------------------------------------------------------------------------- driver flow

    @Test
    void driverRunsTheTripFromStartToFinish() {
        World w = world(TimeSupport.today(clock), TripStatus.APPROVED);
        tx.executeWithoutResult(st -> {
            documentService.issue(w.trip(), DocumentKind.CMR, null, null, DocumentStatus.ISSUED);
            documentService.issue(w.trip(), DocumentKind.LOAD_PLAN, null, null, DocumentStatus.ISSUED);
        });
        as(driverUser, CARRIER, "DRIVER");

        DriverDtos.DriverTrip today = driverService.today(SCOPE, null);
        assertThat(today.number()).isEqualTo(w.trip().getNumber());
        assertThat(today.status()).isEqualTo("PLANNED");

        send("it-" + tag + "-1", "TRIP_STARTED", Map.of("odometer", 100_010));
        DriverDtos.DriverEventResult replay = send("it-" + tag + "-1", "TRIP_STARTED", Map.of("odometer", 1));
        assertThat(replay.trip().startOdometer()).as("replayed action is not applied again").isEqualTo(100_010);
        assertThat(vehicles.findById(w.vehicle().getId()).orElseThrow().getStatus()).isEqualTo(VehicleStatus.ON_ROUTE);

        String pickupId = w.pickup().getId().toString();
        assertThat(send("it-" + tag + "-2", "HU_SCANNED", Map.of("stopId", pickupId, "sscc", "00" + w.ssccs().get(0)))
                .scan().ok()).isTrue();
        assertThat(send("it-" + tag + "-3", "HU_SCANNED", Map.of("stopId", pickupId, "sscc", "123")).scan().code())
                .isEqualTo("HU_UNKNOWN");
        assertThatThrownBy(() -> send("it-" + tag + "-4", "PICKUP_FINISHED", Map.of("stopId", pickupId)))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("SEAL_REQUIRED"));
        send("it-" + tag + "-5", "SEAL_RECORDED", Map.of("stopId", pickupId, "number", "PL-" + tag, "photos", 1));
        send("it-" + tag + "-6", "HU_SCANNED", Map.of("stopId", pickupId, "sscc", w.ssccs().get(1)));
        send("it-" + tag + "-7", "PICKUP_FINISHED", Map.of("stopId", pickupId));

        ShipmentEn picked = shipments.findById(w.shipment().getId()).orElseThrow();
        assertThat(picked.getStatus()).isEqualTo(ShipmentStatus.PICKED_UP);
        assertThat(picked.getPickedUpAt()).isNotNull();

        String deliveryId = w.delivery().getId().toString();
        send("it-" + tag + "-8", "STOP_ARRIVED", Map.of("stopId", deliveryId));
        send("it-" + tag + "-9", "SEAL_CHECKED", Map.of("stopId", deliveryId));
        send("it-" + tag + "-10", "POD_DAMAGE_ADDED", Map.of("stopId", deliveryId, "damage",
                Map.of("sscc", w.ssccs().get(1), "label", "Folia stretch", "kind", "DAMAGED_GOODS", "quantity", 2)));
        PodPhotoStore.PhotoMeta photo = podPhotos.save(w.trip().getId(), w.delivery().getId(), "image/jpeg", "pod.jpg",
                new byte[]{1, 2, 3}, driverUser);
        assertThat(podPhotos.save(w.trip().getId(), w.delivery().getId(), "image/jpeg", "pod.jpg",
                new byte[]{1, 2, 3}, driverUser).id()).as("same bytes → same photo").isEqualTo(photo.id());
        podPhotos.save(w.trip().getId(), w.delivery().getId(), "image/jpeg", "pod2.jpg", new byte[]{4}, driverUser);
        DriverDtos.DriverEventResult delivered = send("it-" + tag + "-11", "DELIVERED",
                Map.of("stopId", deliveryId, "signerName", "Anna Nowak"));
        assertThat(delivered.trip().stops().get(1).pod().photos()).isEqualTo(2);
        assertThat(podPhotos.list(List.of(w.delivery().getId()))).extracting(PodPhotoStore.PhotoMeta::seq).containsExactly(1, 2);
        assertThat(podPhotos.load(photo.id())).hasValueSatisfying(p -> assertThat(p.content()).containsExactly(1, 2, 3));
        assertThat(podPhotos.meta(photo.id())).isPresent();
        assertThat(podPhotos.deleteOlderThan(Instant.EPOCH)).isZero();

        DriverDtos.DriverEventResult finished = send("it-" + tag + "-12", "TRIP_FINISHED", Map.of("odometer", 100_250));

        assertThat(finished.trip().status()).isEqualTo("FINISHED");
        TripEn done = trips.findById(w.trip().getId()).orElseThrow();
        assertThat(done.getStatus()).isEqualTo(TripStatus.COMPLETED);
        assertThat(done.getActualKm()).isEqualTo(240.0);
        assertThat(done.getActualCost()).isPositive();
        VehicleEn back = vehicles.findById(w.vehicle().getId()).orElseThrow();
        assertThat(back.getStatus()).isEqualTo(VehicleStatus.AVAILABLE);
        assertThat(back.getOdometerKm()).isEqualTo(100_250);
        assertThat(shipments.findById(w.shipment().getId()).orElseThrow().getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(stops.findByTripIdOrderBySeq(w.trip().getId())).extracting(TripStopEn::getStatus)
                .containsExactly(StopStatus.PICKED_UP, StopStatus.DELIVERED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM driver_actions WHERE trip_id = ?", Long.class,
                w.trip().getId())).isEqualTo(11L);

        List<TransportDocumentEn> docs = documents.findByTripIdOrderByCreatedAt(w.trip().getId());
        assertThat(docs).extracting(TransportDocumentEn::getKind)
                .containsExactlyInAnyOrder(DocumentKind.CMR, DocumentKind.LOAD_PLAN, DocumentKind.WZ, DocumentKind.POD);
        assertThat(docs).filteredOn(d -> d.getKind() == DocumentKind.CMR).singleElement()
                .extracting(TransportDocumentEn::getStatus).isEqualTo(DocumentStatus.SIGNED);
        assertThat(docs).filteredOn(d -> d.getKind() == DocumentKind.LOAD_PLAN).singleElement()
                .extracting(TransportDocumentEn::getStatus).isEqualTo(DocumentStatus.DONE);
        assertThat(documentService.list(SCOPE, w.trip().getNumber())).hasSize(4)
                .allSatisfy(d -> assertThat(d.number()).matches("[A-Z]+/\\d{4}/\\d{2}/\\d{4}"));

        UUID orderId = w.shipment().getOrderId();
        assertThat(outboxTypes(orderId)).containsSubsequence("ShipmentPickedUp", "ShipmentDelivered");
        assertThat(outbox(orderId, "ShipmentPickedUp")).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("aggregate_type", "Order"));
        JsonNode deliveredEvent = json.tree((String) outbox(orderId, "ShipmentDelivered").getFirst().get("payload"))
                .path("payload");
        assertThat(deliveredEvent.path("inFull").asBoolean()).isFalse();
        assertThat(deliveredEvent.path("shortages").path(0).path("offerId").asString()).isEqualTo("o-1");
        assertThat(deliveredEvent.path("receivedBy").asString()).isEqualTo("Anna Nowak");
        assertThat(outboxTypes(w.trip().getId())).contains("TransportDocumentIssued", "TripCompleted");
        JsonNode completed = json.tree((String) outbox(w.trip().getId(), "TripCompleted").getFirst().get("payload"))
                .path("payload");
        assertThat(completed.path("actualKm").asDouble()).isEqualTo(240.0);
        assertThat(completed.path("stopsDone").asInt()).isEqualTo(2);
    }

    @Test
    void trackingShowsTheOwnStopsOfTheTripToTheBuyerOnly() {
        World w = world(TimeSupport.today(clock), TripStatus.APPROVED);
        as(UUID.randomUUID(), buyer, "BUYER");

        TrackingDtos.ShipmentTracking t = trackingService.tracking(w.shipment().getOrderId());

        assertThat(t.shipmentNumber()).isEqualTo(w.shipment().getNumber());
        assertThat(t.tripNumber()).isEqualTo(w.trip().getNumber());
        assertThat(t.stops()).hasSize(2);
        assertThat(t.stops().getFirst().name()).isEqualTo("Agro-Pol");

        as(UUID.randomUUID(), UUID.randomUUID(), "BUYER");
        assertThatThrownBy(() -> trackingService.tracking(w.shipment().getOrderId()))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("NOT_FOUND"));
    }

    // ------------------------------------------------------------------------------------------- dock slots

    @Test
    void approvedTripBooksADockSlotTheSellerConfirmsLoadsAndSigns() {
        LocalDate date = TimeSupport.today(clock).plusDays(3);
        World w = world(date, TripStatus.APPROVED);
        w.pickup().setWarehouseId(null);
        tx.executeWithoutResult(st -> dockService.createForTrip(w.trip(), List.of(w.pickup(), w.delivery()),
                Map.of(w.shipment().getId().toString(), w.shipment())));

        List<DockSlotEn> slots = dockSlots.findByTripId(w.trip().getId());
        assertThat(slots).hasSize(1);
        DockSlotEn slot = slots.getFirst();
        assertThat(slot.getWarehouseOwnerId()).isEqualTo(seller);
        assertThat(slot.getStatus()).isEqualTo(DockSlotStatus.PROPOSED);
        assertThat(outboxTypes(slot.getId())).containsExactly("DockSlotsAssigned");
        OpsDtos.DockBoard board = dockService.board(SCOPE, date);
        assertThat(board.confirmations()).extracting(OpsDtos.DockConfirmation::tripId).contains(w.trip().getNumber());

        as(UUID.randomUUID(), seller, "SELLER");
        String id = slot.getId().toString();
        DockDtos.LoadingDay day = dockService.confirm(List.of(id));
        assertThat(day.bookings()).singleElement().satisfies(b -> {
            assertThat(b.status()).isEqualTo("CONFIRMED");
            assertThat(b.units()).hasSize(2);
            assertThat(b.tripNo()).isEqualTo(w.trip().getNumber());
        });
        assertThatThrownBy(() -> dockService.scan(id, "999"))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("HU_UNKNOWN"));
        assertThat(dockSlots.findById(slot.getId()).orElseThrow().getForeignScans())
                .as("kept despite the 422 (noRollbackFor)").contains("999");
        dockService.scan(id, w.ssccs().get(0));
        dockService.scan(id, w.ssccs().get(1));
        DockDtos.LoadingDay loaded = dockService.complete(id,
                new DockDtos.CompleteLoadingInput(id, "PL-" + tag, "Kierowca", "Magazynier", null));

        assertThat(loaded.bookings().getFirst().status()).isEqualTo("LOADED");
        assertThat(dockSlots.findById(slot.getId()).orElseThrow().getSealNo()).isEqualTo("PL-" + tag);
        assertThat(stops.findById(w.pickup().getId()).orElseThrow().getSealNumber()).isEqualTo("PL-" + tag);

        tx.executeWithoutResult(st -> dockService.cancelForTrip(w.trip().getId()));
        assertThat(dockSlots.findById(slot.getId()).orElseThrow().getStatus()).isEqualTo(DockSlotStatus.CANCELLED);
    }
}
