package com.marianciuc.nexifly.logistic.planning;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.Enums.RunStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.PlanningRunEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Entities → `planning-types.ts` shapes: run, plan trip (LIFO load plan, cost shares), executed trip (PoD, failure). */
class PlanningViewsTest {

    private final TripRepository trips = mock(TripRepository.class);
    private final TripStopRepository stops = mock(TripStopRepository.class);
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final VehicleTypeRepository types = mock(VehicleTypeRepository.class);
    private final VehicleRepository vehicles = mock(VehicleRepository.class);
    private final DepotRepository depots = mock(DepotRepository.class);
    private final Json json = new Json(JsonMapper.builder().build());
    private final PlanningViews views = new PlanningViews(trips, stops, shipments, types, vehicles, depots, json);
    private final VehicleTypeEn van = TestTypes.van();

    @BeforeEach
    void setUp() {
        van.setLdm(4.0);
        when(types.findById(van.getCode())).thenReturn(Optional.of(van));
    }

    private TripEn trip(String number, TripStatus status) {
        TripEn t = new TripEn();
        t.setId(UUID.randomUUID());
        t.setNumber(number);
        t.setTripDate(LocalDate.of(2026, 11, 27));
        t.setStatus(status);
        t.setPlate("ZS 1001A");
        t.setVehicleTypeCode(van.getCode());
        t.setVehicleDescription("Ducato");
        t.setDriverName("Jan");
        t.setDepotCode("SZC1");
        t.setPlannedKm(123.456);
        t.setPlannedCost(new BigDecimal("410.555"));
        t.setPeakWeightKg(812.34);
        t.setPeakLdm(2.46);
        t.setPlannedSeal("PL4402001");
        return t;
    }

    private ShipmentEn shipment(String number, String order, String solo) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber(number);
        s.setOrderNumber(order);
        s.setSoloCost(solo == null ? null : new BigDecimal(solo));
        return s;
    }

    private TripStopEn stop(TripEn t, int seq, StopKind kind, int pallets, ShipmentEn... onStop) {
        TripStopEn s = new TripStopEn();
        s.setId(UUID.randomUUID());
        s.setTripId(t.getId());
        s.setSeq(seq);
        s.setKind(kind);
        s.setCompany("C" + seq);
        s.setPallets(pallets);
        List<String> ids = new ArrayList<>();
        for (ShipmentEn x : onStop) {
            ids.add(x.getId().toString());
        }
        s.setShipmentIds(json.write(ids));
        return s;
    }

    @Test
    @DisplayName("LIFO load plan: last delivery loaded first, capacity-bounded, empty places stay null")
    void slots() {
        TripEn t = trip("TR-1", TripStatus.DRAFT);
        TripStopEn pickup = stop(t, 1, StopKind.PICKUP, 5);
        TripStopEn first = stop(t, 2, StopKind.DELIVERY, 2);
        TripStopEn last = stop(t, 3, StopKind.DELIVERY, 3);

        List<PlanningDtos.PlanPallet> slots = views.slots(List.of(pickup, first, last), 8);

        assertThat(slots).hasSize(8);
        assertThat(slots.subList(0, 5)).extracting(PlanningDtos.PlanPallet::stop).containsExactly(3, 3, 3, 2, 2);
        assertThat(slots.subList(5, 8)).containsOnlyNulls();
        assertThat(views.slots(List.of(pickup, first, last), 4)).extracting(PlanningDtos.PlanPallet::stop)
                .containsExactly(3, 3, 3, 2);
    }

    @Test
    @DisplayName("cost shares per order ∝ C_solo (missing C_solo counts 1); no solo cost at all → 0 shares")
    void costShares() {
        TripEn t = trip("TR-1", TripStatus.DRAFT);
        ShipmentEn a = shipment("DST/1", "ORD-1", "300");
        ShipmentEn a2 = shipment("DST/2", "ORD-1", "100");
        ShipmentEn b = shipment("DST/3", null, "400");
        Map<String, ShipmentEn> byId = Map.of(a.getId().toString(), a, a2.getId().toString(), a2,
                b.getId().toString(), b);
        List<TripStopEn> list = List.of(stop(t, 1, StopKind.PICKUP, 3, a, a2, b), stop(t, 2, StopKind.DELIVERY, 2, a, a2),
                stop(t, 3, StopKind.DELIVERY, 1, b, shipment("DST/GONE", null, "1")));

        assertThat(views.costShares(list, byId)).extracting(PlanningDtos.TripCostShare::order,
                        PlanningDtos.TripCostShare::share)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("ORD-1", 0.5),
                        org.assertj.core.groups.Tuple.tuple("DST/3", 0.5));
        assertThat(views.costShares(List.of(), byId)).isEmpty();
        // stop shipments: the order number when there is one, unknown ids skipped
        assertThat(views.stopShipments(list.get(2), byId)).containsExactly(new PlanningDtos.StopShipment("DST/3", "DST/3"));
    }

    @Test
    @DisplayName("plan trip: stops sorted by seq, money to 2 decimals, km/weight to 1 decimal, capacities of the type")
    void planTrip() {
        TripEn t = trip("TR-0421", TripStatus.DRAFT);
        t.setRouteSlot(3);
        ShipmentEn a = shipment("DST/1", "ORD-1", null);
        TripStopEn d = stop(t, 2, StopKind.DELIVERY, 1, a);
        d.setEta("09:30");
        d.setWindowFrom("08:00");
        d.setWindowTo("16:00");
        TripStopEn p = stop(t, 1, StopKind.PICKUP, 1, a);

        PlanningDtos.PlanTrip view = views.planTrip(t, List.of(d, p), Map.of(a.getId().toString(), a));

        assertThat(view.id()).isEqualTo("TR-0421");
        assertThat(view.route()).isEqualTo(3);
        assertThat(view.vehicleType()).isEqualTo("VAN");
        assertThat(view.km()).isEqualTo(123.5);
        assertThat(view.cost()).isEqualTo(410.56);
        assertThat(view.weightKg()).isEqualTo(812.3);
        assertThat(view.weightCapacityKg()).isEqualTo(1100);
        assertThat(view.ldm()).isEqualTo(2.5);
        assertThat(view.ldmCapacity()).isEqualTo(4.0);
        assertThat(view.stops()).extracting(PlanningDtos.PlanStop::seq).containsExactly(1, 2);
        assertThat(view.stops().get(1).eta()).isEqualTo("09:30");
        assertThat(view.slots()).hasSize(8);
        assertThat(view.costShares()).singleElement().satisfies(c -> assertThat(c.share()).isEqualTo(1.0));
        assertThat(view.depot()).isNull();
    }

    @Test
    @DisplayName("plan trip carries the depot coordinates planned km already includes")
    void planTripDepot() {
        TripEn t = trip("TR-0421", TripStatus.DRAFT);
        UUID carrier = UUID.randomUUID();
        t.setCarrierCompanyId(carrier);
        DepotEn depot = new DepotEn();
        depot.setCode("SZC1");
        depot.setName("SZC1 · Szczecin");
        depot.setLat(53.4129);
        depot.setLng(14.5869);
        when(depots.findByCarrierCompanyIdAndCode(carrier, "SZC1")).thenReturn(Optional.of(depot));

        PlanningDtos.PlanTrip view = views.planTrip(t, List.of(), Map.of());

        assertThat(view.depot()).isNotNull();
        assertThat(view.depot().code()).isEqualTo("SZC1");
        assertThat(view.depot().name()).isEqualTo("SZC1 · Szczecin");
        assertThat(view.depot().lat()).isEqualTo(53.4129);
        assertThat(view.depot().lng()).isEqualTo(14.5869);
    }

    @Test
    @DisplayName("run view: trips with their stops, unassigned list, rounded totals, progress only while in progress")
    void run() {
        PlanningRunEn r = new PlanningRunEn();
        r.setId(1201L);
        r.setDeliveryDate(LocalDate.of(2026, 11, 27));
        r.setStatus(RunStatus.PROPOSED);
        r.setCreatedAt(Instant.parse("2026-11-26T14:00:00Z"));
        r.setComputedAt(Instant.parse("2026-11-26T14:00:12Z"));
        r.setParams(json.write(new PlanningDtos.PlanningParams(20, "SZC1", List.of("VAN"), true)));
        r.setUnassigned(json.write(List.of(new PlanningDtos.UnassignedShipment("DST/9", "A → B", "why"))));
        r.setSoloCost(new BigDecimal("1000.004"));
        r.setNaiveKm(250.04);
        r.setCo2Kg(30.06);
        r.setNaiveCo2Kg(60.04);
        r.setProgress(100);
        TripEn t = trip("TR-0421", TripStatus.DRAFT);
        TripEn empty = trip("TR-0422", TripStatus.CANCELLED);
        ShipmentEn a = shipment("DST/1", "ORD-1", "100");
        when(trips.findByRunIdOrderByRouteSlot(1201L)).thenReturn(List.of(t, empty));
        when(stops.findByTripIdInOrderBySeq(any())).thenReturn(List.of(stop(t, 1, StopKind.PICKUP, 1, a),
                stop(t, 2, StopKind.DELIVERY, 1, a)));
        when(shipments.findByIdIn(any())).thenReturn(List.of(a));

        PlanningDtos.PlanningRun view = views.run(r);

        assertThat(view.id()).isEqualTo("1201");
        assertThat(view.number()).isEqualTo(1201);
        assertThat(view.computedAt()).isEqualTo("2026-11-26T14:00:12Z");
        assertThat(view.params().depot()).isEqualTo("SZC1");
        assertThat(view.trips()).extracting(PlanningDtos.PlanTrip::id).containsExactly("TR-0421", "TR-0422");
        assertThat(view.trips().get(0).stops()).hasSize(2);
        assertThat(view.trips().get(1).stops()).isEmpty();
        assertThat(view.unassigned()).extracting(PlanningDtos.UnassignedShipment::number).containsExactly("DST/9");
        assertThat(view.soloCost()).isEqualTo(1000.0);
        assertThat(view.naiveKm()).isEqualTo(250.0);
        assertThat(view.co2Kg()).isEqualTo(30.1);
        assertThat(view.progress()).isNull();

        r.setStatus(RunStatus.SOLVING);
        r.setComputedAt(null);
        r.setUnassigned(null);
        r.setProgress(50);
        when(trips.findByRunIdOrderByRouteSlot(1201L)).thenReturn(List.of());
        PlanningDtos.PlanningRun running = views.run(r);
        assertThat(running.progress()).isEqualTo(50);
        assertThat(running.computedAt()).isNull();
        assertThat(running.unassigned()).isEmpty();
        assertThat(running.trips()).isEmpty();
        verify(stops, org.mockito.Mockito.times(1)).findByTripIdInOrderBySeq(any());   // not for an empty list
    }

    @Test
    @DisplayName("executed trip: PoD with seal check and shortages, failure reasons translated, live position")
    void executedTrip() {
        TripEn t = trip("TR-0427", TripStatus.IN_PROGRESS);
        t.setRunId(1201L);
        t.setActualKm(98.76);
        t.setActualDurationMin(250);
        VehicleEn v = new VehicleEn();
        v.setId(UUID.randomUUID());
        v.setLastLat(53.43);
        v.setLastLng(14.55);
        t.setVehicleId(v.getId());
        when(vehicles.findById(v.getId())).thenReturn(Optional.of(v));
        ShipmentEn a = shipment("DST/1", "ORD-1", "100");
        TripStopEn pickup = stop(t, 1, StopKind.PICKUP, 2, a);
        pickup.setStatus(StopStatus.PICKED_UP);
        pickup.setSealNumber("PL9999999");
        pickup.setSealCheck("mismatch");
        TripStopEn delivered = stop(t, 2, StopKind.DELIVERY, 1, a);
        delivered.setStatus(StopStatus.DELIVERED);
        delivered.setPod("{\"signerName\":\"Anna\",\"signedAt\":\"2026-11-27T10:12:00Z\",\"photos\":2}");
        delivered.setDamages("[{\"label\":\"EUR 1\",\"kind\":\"DAMAGED\",\"quantity\":2},{\"label\":\"EUR 2\","
                + "\"kind\":\"MISSING\"}]");
        TripStopEn failed = stop(t, 3, StopKind.DELIVERY, 1, a);
        failed.setStatus(StopStatus.DELIVERY_FAILED);
        failed.setFailure("{\"reason\":\"NO_RECIPIENT\",\"comment\":\"zamknięte\"}");
        TripStopEn refused = stop(t, 4, StopKind.DELIVERY, 1, a);
        refused.setFailure("{\"reason\":\"REFUSED\"}");
        TripStopEn wrong = stop(t, 5, StopKind.DELIVERY, 1, a);
        wrong.setFailure("{\"reason\":\"WRONG_ADDRESS\",\"comment\":\"\"}");
        TripStopEn other = stop(t, 6, StopKind.DELIVERY, 1, a);
        other.setFailure("{\"reason\":\"FLAT_TYRE\"}");
        TripStopEn skipped = stop(t, 7, StopKind.DELIVERY, 1, a);
        skipped.setStatus(StopStatus.SKIPPED);
        TripStopEn cleanPod = stop(t, 8, StopKind.DELIVERY, 1, a);
        cleanPod.setPod("{}");

        PlanningDtos.Trip view = views.trip(t, List.of(other, pickup, delivered, failed, refused, wrong, skipped,
                cleanPod), Map.of(a.getId().toString(), a));

        assertThat(view.runId()).isEqualTo("1201");
        assertThat(view.actualKm()).isEqualTo(98.8);
        assertThat(view.actualDurationMin()).isEqualTo(250);
        assertThat(view.position()).isEqualTo(new PlanningDtos.Position(53.43, 14.55));
        assertThat(view.stops()).extracting(PlanningDtos.TripStop::seq).containsExactly(1, 2, 3, 4, 5, 6, 7, 8);
        PlanningDtos.TripProofOfDelivery pod = view.stops().get(1).pod();
        assertThat(pod.receivedBy()).isEqualTo("Anna");
        assertThat(pod.at()).isEqualTo("2026-11-27T10:12:00Z");
        assertThat(pod.seal()).isEqualTo("PL9999999");                    // the seal recorded at the stop wins
        assertThat(pod.sealOk()).isFalse();
        assertThat(pod.shortages()).isEqualTo("EUR 1 · DAMAGED ×2; EUR 2 · MISSING ×1");
        assertThat(pod.photos()).isEqualTo(2);
        assertThat(view.stops().get(7).pod().shortages()).isNull();
        assertThat(view.stops().get(7).pod().receivedBy()).isEmpty();
        assertThat(view.stops()).extracting(PlanningDtos.TripStop::failureReason).containsExactly(null, null,
                "Brak odbiorcy — zamknięte", "Odmowa przyjęcia", "Błędny adres", "FLAT_TYRE", null, null);
        assertThat(view.stops().get(6).status()).isEqualTo("PENDING");     // skipped stops show as still to do
        assertThat(view.stops().get(0).pod()).isNull();
    }

    @Test
    @DisplayName("trip lists: planned seal when no stop recorded one; no position unless IN_PROGRESS with a signal")
    void tripsAndPosition() {
        TripEn approved = trip("TR-1", TripStatus.APPROVED);
        approved.setVehicleId(UUID.randomUUID());
        TripEn running = trip("TR-2", TripStatus.IN_PROGRESS);
        VehicleEn silent = new VehicleEn();
        silent.setId(UUID.randomUUID());
        running.setVehicleId(silent.getId());
        when(vehicles.findById(silent.getId())).thenReturn(Optional.of(silent));
        TripEn unknownVehicle = trip("TR-3", TripStatus.IN_PROGRESS);
        unknownVehicle.setVehicleId(UUID.randomUUID());
        ShipmentEn a = shipment("DST/1", null, null);
        TripStopEn delivered = stop(approved, 1, StopKind.DELIVERY, 1, a);
        delivered.setPod("{\"signerName\":\"Ola\"}");
        when(stops.findByTripIdInOrderBySeq(any())).thenReturn(List.of(delivered));
        when(stops.findByTripIdOrderBySeq(running.getId())).thenReturn(List.of());
        when(shipments.findByIdIn(any())).thenReturn(List.of(a));

        List<PlanningDtos.Trip> list = views.trips(List.of(approved, running, unknownVehicle));

        assertThat(list).extracting(PlanningDtos.Trip::id).containsExactly("TR-1", "TR-2", "TR-3");
        assertThat(list.get(0).stops().get(0).pod().seal()).isEqualTo("PL4402001");
        assertThat(list.get(0).stops().get(0).pod().sealOk()).isTrue();
        assertThat(list.get(0).stops().get(0).shipments()).containsExactly(new PlanningDtos.StopShipment("DST/1", "DST/1"));
        assertThat(list.get(0).runId()).isNull();
        assertThat(list.get(0).actualKm()).isNull();
        assertThat(list).extracting(PlanningDtos.Trip::position).containsOnlyNulls();
        verify(vehicles, never()).findById(approved.getVehicleId());
        assertThat(views.trip(running).stops()).isEmpty();
        assertThat(views.stopsOf(List.of())).isEmpty();
        assertThat(views.shipmentsOf(List.of())).isEmpty();
        assertThat(PlanningViews.iso(null)).isNull();
        assertThat(PlanningViews.iso(Instant.EPOCH)).isEqualTo("1970-01-01T00:00:00Z");
        assertThat(PlanningViews.hhmm(Instant.parse("2026-11-27T07:30:00Z"))).isEqualTo("08:30");
        assertThat(PlanningViews.money(null)).isZero();
        assertThat(PlanningViews.round1(2.25)).isCloseTo(2.3, within(1e-9));
    }
}
