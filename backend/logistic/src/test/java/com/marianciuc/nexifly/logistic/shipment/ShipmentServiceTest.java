package com.marianciuc.nexifly.logistic.shipment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.NumberSequences;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.HandlingUnitEn;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ProductLoadProfileRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.load.LoadCalculator;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.routing.Gazetteer;
import com.marianciuc.nexifly.logistic.tariff.SoloCostEstimator;
import com.marianciuc.nexifly.logistic.trip.TripEditing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Shipment lifecycle owned by the saga: CreateShipments, CancelShipments, warehouse readiness (vault 10 §3, §4.1). */
class ShipmentServiceTest {

    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final CarrierScope SCOPE = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);
    static final UUID SELLER = UUID.randomUUID();
    static final UUID BUYER = UUID.randomUUID();
    /** Friday 2026-11-27 09:00 Warsaw. */
    static final Instant NOW = Instant.parse("2026-11-27T08:00:00Z");

    final Json json = new Json(JsonMapper.builder().build());
    final ShipmentRepository shipments = mock(ShipmentRepository.class);
    final HandlingUnitRepository units = mock(HandlingUnitRepository.class);
    final PickupPointRepository pickupPoints = mock(PickupPointRepository.class);
    final VehicleTypeRepository vehicleTypes = mock(VehicleTypeRepository.class);
    final DepotRepository depots = mock(DepotRepository.class);
    final ProductLoadProfileRepository profiles = mock(ProductLoadProfileRepository.class);
    final SoloCostEstimator soloCost = mock(SoloCostEstimator.class);
    final NumberSequences sequences = mock(NumberSequences.class);
    final LogisticsEventPublisher events = mock(LogisticsEventPublisher.class);
    final TripEditing tripEditing = mock(TripEditing.class);
    final MutableClock clock = new MutableClock(NOW);
    final AtomicLong serial = new AtomicLong(100);

    ShipmentService service(boolean autoReady) {
        return new ShipmentService(shipments, units, pickupPoints, vehicleTypes, depots, new LoadCalculator(),
                new LoadProfiles(profiles, json), soloCost, new Gazetteer(), sequences, events, tripEditing,
                new LogisticsProperties(CARRIER, null, null, null, new LogisticsProperties.Shipments(autoReady), null),
                json, clock);
    }

    ShipmentService service;

    @BeforeEach
    void setUp() {
        service = service(false);
        when(sequences.next(any(), anyString(), anyLong())).thenAnswer(inv -> serial.incrementAndGet());
        when(profiles.findById(any())).thenReturn(Optional.empty());
        DepotEn depot = new DepotEn();
        depot.setCode("SZZ");
        when(soloCost.estimate(any(), anyInt(), any(), any(), any(), any())).thenReturn(new SoloCostEstimator.Estimate(
                TestTypes.van(), depot, 120, 100, 30, new BigDecimal("410.00"), 15, 10, 2, 0, true,
                MatrixSource.FALLBACK, CrewMode.SOLO, 0, BigDecimal.ZERO));
        when(shipments.findByOrderIdAndWarehouseId(any(), any())).thenReturn(Optional.empty());
    }

    JsonNode tree(Object o) {
        return json.tree(json.write(o));
    }

    Map<String, Object> command(UUID orderId, List<?> pickups) {
        Map<String, Object> p = new java.util.LinkedHashMap<>();
        p.put("orderId", orderId.toString());
        p.put("orderNumber", "ZAM/2026/11/0042");
        p.put("sellerCompanyId", SELLER.toString());
        p.put("buyerCompanyId", BUYER.toString());
        p.put("buyerName", "Hurtownia Bałtyk");
        p.put("dropOff", Map.of("address", "ul. Marynarki Polskiej 55, 80-557 Gdańsk",
                "locationId", UUID.randomUUID().toString()));
        p.put("window", Map.of("from", "2026-11-30T08:00:00+01:00", "to", "2026-11-30T12:00:00+01:00"));
        p.put("deliveryPriceNet", Map.of("amount", "300.00", "currency", "PLN"));
        p.put("quoteId", UUID.randomUUID().toString());
        p.put("pickups", pickups);
        return p;
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> publishedCreated(UUID orderId) {
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(events).publish(eq("ShipmentsCreated"), eq("Order"), eq(orderId), captor.capture());
        return captor.getValue();
    }

    // ------------------------------------------------------------------------------------------- CreateShipments

    @Test
    void createShipmentsMakesOneShipmentPerWarehouseWithUnitsAndSoloCost() {
        UUID orderId = UUID.randomUUID();
        UUID wh1 = UUID.randomUUID();
        UUID wh2 = UUID.randomUUID();
        PickupPointEn pp = new PickupPointEn();
        pp.setWarehouseId(wh1);
        pp.setCompanyName("Agro-Pol · Szczecin");
        pp.setAddress("ul. Gdańska 14, 70-660 Szczecin");
        pp.setLat(53.43);
        pp.setLng(14.55);
        when(pickupPoints.findById(wh1)).thenReturn(Optional.of(pp));
        when(pickupPoints.findById(wh2)).thenReturn(Optional.empty());
        PickupPointEn own = new PickupPointEn();
        own.setLat(51.1);
        own.setLng(17.0);
        when(pickupPoints.findByOwnerCompanyIdOrderByCode(SELLER)).thenReturn(List.of(own));

        List<ShipmentEn> created = service.createShipments(tree(command(orderId, List.of(
                Map.of("warehouseId", wh1.toString(), "lines", List.of(Map.of("offerId", "o-1", "qty", 80))),
                Map.of("warehouseId", wh2.toString(), "lines", List.of(Map.of("offerId", "o-2", "qty", 2.2)))))));

        assertThat(created).hasSize(2);
        ShipmentEn a = created.get(0);
        assertThat(a.getNumber()).isEqualTo("DST/2026/11/0101");
        assertThat(a.getKind()).isEqualTo(ShipmentKind.ORDER);
        assertThat(a.getStatus()).isEqualTo(ShipmentStatus.AWAITING_READINESS);
        assertThat(a.getCarrierCompanyId()).isEqualTo(CARRIER);
        assertThat(a.getOrderNumber()).isEqualTo("ZAM/2026/11/0042");
        assertThat(a.getSenderName()).isEqualTo("Agro-Pol · Szczecin");
        assertThat(a.getPickupAddress()).isEqualTo("ul. Gdańska 14, 70-660 Szczecin");
        assertThat(a.getPickupLat()).isEqualTo(53.43);
        assertThat(a.getReceiverName()).isEqualTo("Hurtownia Bałtyk");
        assertThat(a.getDropoffCity()).isEqualTo("Gdańsk");
        assertThat(a.getDropoffLat()).as("geocoded Gdańsk").isEqualTo(54.3520);
        assertThat(a.getWindowFrom()).isEqualTo(Instant.parse("2026-11-30T07:00:00Z"));
        assertThat(a.getWindowTo()).isEqualTo(Instant.parse("2026-11-30T11:00:00Z"));
        assertThat(a.getPoolDate()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(a.getDeliveryPriceNet()).as("split between the pickups").isEqualByComparingTo("150.00");
        assertThat(a.getSoloCost()).isEqualByComparingTo("410.00");
        assertThat(a.getHuCount()).isEqualTo(2);
        assertThat(a.getWeightKg()).isGreaterThan(0);
        assertThat(json.tree(a.getLines()).path(0).path("offerId").asString()).isEqualTo("o-1");

        ShipmentEn b = created.get(1);
        assertThat(b.getSenderName()).as("no pickup point and no seller name").isEqualTo("Magazyn sprzedawcy");
        assertThat(b.getPickupLat()).as("seller's own pickup point").isEqualTo(51.1);
        assertThat(b.getHuCount()).isEqualTo(1);

        verify(shipments, org.mockito.Mockito.times(2)).save(any());
        ArgumentCaptor<HandlingUnitEn> hu = ArgumentCaptor.forClass(HandlingUnitEn.class);
        verify(units, org.mockito.Mockito.times(3)).save(hu.capture());
        assertThat(hu.getAllValues()).allSatisfy(u -> assertThat(u.getSscc()).hasSize(20).startsWith("00"));
        assertThat(hu.getAllValues().get(0).getSeq()).isEqualTo(1);
        assertThat(hu.getAllValues().get(1).getSeq()).isEqualTo(2);

        Map<String, Object> p = publishedCreated(orderId);
        assertThat(p).containsEntry("orderNumber", "ZAM/2026/11/0042").containsEntry("buyerCompanyId", BUYER)
                .containsEntry("sellerCompanyId", SELLER);
        assertThat((List<?>) p.get("shipments")).hasSize(2);
        @SuppressWarnings("unchecked")
        Map<String, Object> first = (Map<String, Object>) ((List<?>) p.get("shipments")).get(0);
        assertThat(first).containsEntry("shipmentNumber", "DST/2026/11/0101").containsEntry("status", "AWAITING_READINESS")
                .containsKey("load");
    }

    @Test
    void createShipmentsIsIdempotentPerOrderAndWarehouse() {
        UUID orderId = UUID.randomUUID();
        UUID wh = UUID.randomUUID();
        ShipmentEn existing = new ShipmentEn();
        existing.setId(UUID.randomUUID());
        existing.setNumber("DST/2026/11/0007");
        existing.setStatus(ShipmentStatus.READY_FOR_PLANNING);
        when(shipments.findByOrderIdAndWarehouseId(orderId, wh)).thenReturn(Optional.of(existing));

        List<ShipmentEn> result = service.createShipments(tree(command(orderId,
                List.of(Map.of("warehouseId", wh.toString(), "lines", List.of())))));

        assertThat(result).containsExactly(existing);
        verify(shipments, never()).save(any());
        assertThat((List<?>) publishedCreated(orderId).get("shipments")).hasSize(1);
    }

    @Test
    void createShipmentsWithoutOrderIdIsRejected() {
        assertThatThrownBy(() -> service.createShipments(tree(Map.of("orderId", "not-a-uuid"))))
                .isInstanceOf(DomainException.class).extracting("code").isEqualTo("COMMAND_INVALID");
    }

    @Test
    void autoReadyFallbacksAndCoordinatesFromTheCommand() {
        service = service(true);
        when(soloCost.estimate(any(), anyInt(), any(), any(), any(), any())).thenThrow(new IllegalStateException("no depot"));
        UUID orderId = UUID.randomUUID();
        Map<String, Object> p = new java.util.LinkedHashMap<>();
        p.put("orderId", orderId.toString());
        p.put("orderNumber", "ZAM-9");
        p.put("sellerName", "Sprzedawca X");
        p.put("dropOff", Map.of("lat", 50.06, "lng", 19.94, "address", "Rynek 1, 31-042 Kraków"));
        p.put("window", Map.of("from", "2026-11-20T08:00:00+01:00", "to", "garbage"));
        p.put("deliveryPriceNet", Map.of("amount", "n/a"));
        p.put("pickups", List.of(Map.of("lines", List.of())));

        ShipmentEn s = service.createShipments(tree(p)).getFirst();

        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
        assertThat(s.getWarehouseId()).isNull();
        assertThat(s.getSenderName()).isEqualTo("Sprzedawca X");
        assertThat(s.getPickupLat()).as("Poland centre").isEqualTo(Gazetteer.POLAND_CENTRE.lat());
        assertThat(s.getDropoffLat()).isEqualTo(50.06);
        assertThat(s.getDropoffLng()).isEqualTo(19.94);
        assertThat(s.getReceiverName()).isEqualTo("Odbiorca · Kraków");
        assertThat(s.getPoolDate()).as("window in the past → today").isEqualTo(LocalDate.of(2026, 11, 27));
        assertThat(s.getWindowTo()).as("unparseable end → from + 4 h").isEqualTo(s.getWindowFrom().plusSeconds(4 * 3600));
        assertThat(s.getDeliveryPriceNet()).isNull();
        assertThat(s.getSoloCost()).as("estimator failure is tolerated").isNull();
        assertThat(s.getHuCount()).isZero();
    }

    @Test
    void receiverFallsBackToDropOffNameOrOrderNumberAndWindowDefaultsToTomorrow() {
        UUID orderId = UUID.randomUUID();
        Map<String, Object> p = new java.util.LinkedHashMap<>();
        p.put("orderId", orderId.toString());
        p.put("orderNumber", "ZAM-1");
        p.put("dropOff", Map.of("companyName", "Odbiorca Sp. z o.o."));
        p.put("pickups", List.of(Map.of()));
        ShipmentEn named = service.createShipments(tree(p)).getFirst();
        assertThat(named.getReceiverName()).isEqualTo("Odbiorca Sp. z o.o.");
        assertThat(named.getWindowFrom()).isEqualTo(NOW.plusSeconds(86_400));
        assertThat(named.getDropoffLat()).isEqualTo(Gazetteer.POLAND_CENTRE.lat());

        p.put("orderId", UUID.randomUUID().toString());
        p.put("dropOff", Map.of());
        assertThat(service.createShipments(tree(p)).getFirst().getReceiverName()).isEqualTo("Odbiorca ZAM-1");
    }

    @Test
    void pickupPointWithAutoReadySkipsTheReadinessStep() {
        UUID wh = UUID.randomUUID();
        PickupPointEn pp = new PickupPointEn();
        pp.setWarehouseId(wh);
        pp.setCompanyName("Auto");
        pp.setAddress("");
        pp.setAutoReady(true);
        when(pickupPoints.findById(wh)).thenReturn(Optional.of(pp));
        ShipmentEn s = service.createShipments(tree(command(UUID.randomUUID(),
                List.of(Map.of("warehouseId", wh.toString()))))).getFirst();
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
    }

    // ------------------------------------------------------------------------------------------- CancelShipments

    ShipmentEn shipment(ShipmentStatus status, UUID tripId) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber("DST/2026/11/" + status.ordinal());
        s.setOrderId(UUID.randomUUID());
        s.setStatus(status);
        s.setTripId(tripId);
        s.setPoolDate(LocalDate.of(2026, 11, 25));
        return s;
    }

    @Test
    void cancelRemovesNotPickedUpShipmentsAndDetachesThemFromTheirTrip() {
        UUID orderId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();
        ShipmentEn planned = shipment(ShipmentStatus.PLANNED, tripId);
        ShipmentEn waiting = shipment(ShipmentStatus.AWAITING_READINESS, null);
        ShipmentEn picked = shipment(ShipmentStatus.PICKED_UP, tripId);
        when(shipments.findByOrderIdOrderByCreatedAt(orderId)).thenReturn(List.of(planned, waiting, picked));

        service.cancelShipments(orderId, "ORDER_CANCELLED");

        assertThat(planned.getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
        assertThat(planned.getTripId()).isNull();
        assertThat(waiting.getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
        assertThat(picked.getStatus()).as("physical fact wins").isEqualTo(ShipmentStatus.PICKED_UP);
        assertThat(picked.getTripId()).isEqualTo(tripId);
        verify(tripEditing).detachShipment(tripId, planned.getId());
        verify(tripEditing, never()).detachShipment(tripId, picked.getId());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> extra = ArgumentCaptor.forClass(Map.class);
        verify(events).shipmentEvent(eq("ShipmentCancelled"), eq(planned), extra.capture());
        assertThat(extra.getValue()).containsEntry("previousStatus", "PLANNED").containsEntry("removedFromTripId", tripId)
                .containsEntry("reason", "ORDER_CANCELLED");
        verify(events).shipmentEvent(eq("ShipmentCancelled"), eq(waiting), any());
        verify(events, never()).shipmentEvent(eq("ShipmentCancelled"), eq(picked), any());
    }

    // ------------------------------------------------------------------------------------------- readiness

    @Test
    void markReadyMovesAwaitingShipmentsToThePoolOfToday() {
        ShipmentEn s = shipment(ShipmentStatus.AWAITING_READINESS, null);
        assertThat(service.markReady(s).getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
        assertThat(s.getPoolDate()).isEqualTo(LocalDate.of(2026, 11, 27));
        assertThat(s.getUpdatedAt()).isEqualTo(NOW);

        ShipmentEn future = shipment(ShipmentStatus.AWAITING_READINESS, null);
        future.setPoolDate(LocalDate.of(2026, 12, 2));
        service.markReady(future);
        assertThat(future.getPoolDate()).isEqualTo(LocalDate.of(2026, 12, 2));

        ShipmentEn planned = shipment(ShipmentStatus.PLANNED, null);
        assertThat(service.markReady(planned).getStatus()).as("idempotent").isEqualTo(ShipmentStatus.PLANNED);
    }

    @Test
    void markOrderReadyFiltersByWarehouse() {
        UUID orderId = UUID.randomUUID();
        UUID wh = UUID.randomUUID();
        ShipmentEn a = shipment(ShipmentStatus.AWAITING_READINESS, null);
        a.setWarehouseId(wh);
        ShipmentEn b = shipment(ShipmentStatus.AWAITING_READINESS, null);
        b.setWarehouseId(UUID.randomUUID());
        when(shipments.findByOrderIdOrderByCreatedAt(orderId)).thenReturn(List.of(a, b));

        assertThat(service.markOrderReady(orderId, wh)).containsExactly(a);
        assertThat(a.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
        assertThat(b.getStatus()).isEqualTo(ShipmentStatus.AWAITING_READINESS);

        assertThat(service.markOrderReady(orderId, null)).containsExactly(a, b);
        assertThat(b.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
        verify(units, never()).deleteAll(any());
    }

    HandlingUnitEn unit(ShipmentEn s, String sscc, boolean locked) {
        HandlingUnitEn hu = new HandlingUnitEn();
        hu.setId(UUID.randomUUID());
        hu.setShipmentId(s.getId());
        hu.setSscc(sscc);
        hu.setKind(HuKind.EUR);
        hu.setLengthMm(1200);
        hu.setWidthMm(1000);
        hu.setHeightMm(1500);
        hu.setWeightKg(200);
        hu.setStackable(true);
        hu.setLocked(locked);
        return hu;
    }

    @Test
    void packedUnitsReplaceThePlannedOnes() {
        UUID orderId = UUID.randomUUID();
        ShipmentEn s = shipment(ShipmentStatus.AWAITING_READINESS, null);
        s.setWeightKg(400);
        List<HandlingUnitEn> planned = List.of(unit(s, "00359012340000000017", false));
        when(shipments.findByOrderIdOrderByCreatedAt(orderId)).thenReturn(List.of(s));
        when(units.findByShipmentIdOrderBySeq(s.getId())).thenReturn(planned);
        when(units.findBySscc(anyString())).thenReturn(Optional.empty());
        when(units.findBySscc("359012340000000024")).thenReturn(Optional.of(new HandlingUnitEn()));

        service.markOrderReady(orderId, null, List.of(
                new ShipmentService.ReadyUnit("(00)3590 1234 0000 0001 17", "PALLET", 310),
                new ShipmentService.ReadyUnit("00359012340000000024", "PALLET", 100),
                new ShipmentService.ReadyUnit("359012340000000031", "BOX", 0)));

        verify(units).deleteAll(planned);
        ArgumentCaptor<HandlingUnitEn> saved = ArgumentCaptor.forClass(HandlingUnitEn.class);
        verify(units, org.mockito.Mockito.times(2)).save(saved.capture());
        HandlingUnitEn first = saved.getAllValues().get(0);
        assertThat(first.getSscc()).isEqualTo("359012340000000117");
        assertThat(first.getSeq()).isEqualTo(1);
        assertThat(first.getKind()).isEqualTo(HuKind.EUR);
        assertThat(first.getWidthMm()).as("dimensions from the planned unit").isEqualTo(1000);
        assertThat(first.getWeightKg()).isEqualTo(310);
        assertThat(first.isStackable()).isTrue();
        HandlingUnitEn box = saved.getAllValues().get(1);
        assertThat(box.getKind()).isEqualTo(HuKind.PARCELS);
        assertThat(box.getWeightKg()).as("planned weight when inventory sends none").isEqualTo(200);
        assertThat(box.getSeq()).isEqualTo(2);
        assertThat(s.getHuCount()).isEqualTo(2);
        assertThat(s.getWeightKg()).isEqualTo(510);
    }

    @Test
    void packedUnitsWithoutTemplateUseEurDefaultsAndLockedUnitsAreKept() {
        UUID orderId = UUID.randomUUID();
        ShipmentEn s = shipment(ShipmentStatus.AWAITING_READINESS, null);
        s.setWeightKg(50);
        when(shipments.findByOrderIdOrderByCreatedAt(orderId)).thenReturn(List.of(s));
        when(units.findByShipmentIdOrderBySeq(s.getId())).thenReturn(new ArrayList<>());
        when(units.findBySscc(anyString())).thenReturn(Optional.empty());

        service.markOrderReady(orderId, null, List.of(new ShipmentService.ReadyUnit("359012340000000048", "PALLET", 0)));
        ArgumentCaptor<HandlingUnitEn> saved = ArgumentCaptor.forClass(HandlingUnitEn.class);
        verify(units).save(saved.capture());
        assertThat(saved.getValue().getLengthMm()).isEqualTo(1200);
        assertThat(saved.getValue().getWidthMm()).isEqualTo(800);
        assertThat(saved.getValue().getHeightMm()).isEqualTo(1200);
        assertThat(saved.getValue().getWeightKg()).isZero();
        assertThat(saved.getValue().isStackable()).isFalse();
        assertThat(s.getWeightKg()).as("no weight → keep the planned one").isEqualTo(50);

        ShipmentEn locked = shipment(ShipmentStatus.READY_FOR_PLANNING, null);
        UUID order2 = UUID.randomUUID();
        when(shipments.findByOrderIdOrderByCreatedAt(order2)).thenReturn(List.of(locked));
        when(units.findByShipmentIdOrderBySeq(locked.getId())).thenReturn(List.of(unit(locked, "x", true)));
        service.markOrderReady(order2, null, List.of(new ShipmentService.ReadyUnit("359012340000000055", "PALLET", 1)));
        verify(units, org.mockito.Mockito.times(1)).deleteAll(any());
        verify(units).save(any());
    }

    // ------------------------------------------------------------------------------------------- helpers

    @Test
    void numbersAndJsonHelpers() {
        when(sequences.next(any(), eq("DST/2026/03"), eq(100L))).thenReturn(87L);
        assertThat(service.nextNumber(SCOPE, LocalDate.of(2026, 3, 1))).isEqualTo("DST/2026/03/0087");

        JsonNode n = tree(Map.of("a", "", "b", UUID.randomUUID().toString(), "t", "x", "d", "12.5"));
        assertThat(ShipmentService.uuid(n, "a")).isNull();
        assertThat(ShipmentService.uuid(n, "missing")).isNull();
        assertThat(ShipmentService.uuid(n, "t")).isNull();
        assertThat(ShipmentService.uuid(n, "b")).isNotNull();
        assertThat(ShipmentService.text(n, "missing")).isNull();
        assertThat(ShipmentService.firstText(n, "a", "t")).isEqualTo("x");
        assertThat(ShipmentService.firstText(n, "a")).isNull();
        assertThat(ShipmentService.instant(null, NOW)).isEqualTo(NOW);
        assertThat(ShipmentService.instant(n.path("missing"), NOW)).isEqualTo(NOW);
        assertThat(ShipmentService.decimal(null)).isNull();
        assertThat(ShipmentService.decimal(n.path("missing"))).isNull();
        assertThat(ShipmentService.decimal(n.path("d"))).isEqualByComparingTo("12.5");
        assertThat(ShipmentService.decimal(n.path("t"))).isNull();
    }
}
