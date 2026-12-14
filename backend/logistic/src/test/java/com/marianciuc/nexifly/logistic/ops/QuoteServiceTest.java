package com.marianciuc.nexifly.logistic.ops;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DeliveryQuoteEn;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.repo.DeliveryQuoteRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.load.LoadResult;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.routing.Gazetteer;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.tariff.SoloCostEstimator;
import com.marianciuc.nexifly.logistic.tariff.TariffCalculator;
import com.marianciuc.nexifly.logistic.tariff.TariffService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Checkout quote (ADR-025): C_solo of the smallest feasible vehicle, P = C_solo·(1+m)·(1−d·ŝ), valid 30 min. */
class QuoteServiceTest {

    /** Friday 2026-11-27, 09:00 Warsaw (before the 14:00 cut-off). */
    static final Instant NOW = Instant.parse("2026-11-27T08:00:00Z");
    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID SELLER = UUID.randomUUID();
    static final UUID BUYER = UUID.randomUUID();

    final Json json = new Json(JsonMapper.builder().build());
    final DeliveryQuoteRepository quotes = mock(DeliveryQuoteRepository.class);
    final PickupPointRepository pickupPoints = mock(PickupPointRepository.class);
    final ShipmentRepository shipments = mock(ShipmentRepository.class);
    final VehicleTypeRepository types = mock(VehicleTypeRepository.class);
    final DepotRepository depots = mock(DepotRepository.class);
    final SoloCostEstimator estimator = mock(SoloCostEstimator.class);
    final TariffService tariff = mock(TariffService.class);
    final MutableClock clock = new MutableClock(NOW);
    final QuoteService service = new QuoteService(quotes, pickupPoints, shipments, types, depots, estimator, tariff,
            new Gazetteer(), new LogisticsProperties(CARRIER, null, null, null, null, null), json, clock);

    SoloCostEstimator.Estimate estimate;

    @BeforeEach
    void setUp() {
        DepotEn depot = new DepotEn();
        depot.setCode("SZZ");
        estimate = new SoloCostEstimator.Estimate(TestTypes.van(), depot, 120, 100.4, 30, new BigDecimal("410.00"),
                15.2, 10, 2, 45, true, MatrixSource.GRAPHHOPPER, CrewMode.SOLO, 0, BigDecimal.ZERO);
        when(estimator.estimate(any(), anyInt(), any(), any(), any(), any())).thenReturn(estimate);
        when(tariff.margin()).thenReturn(new BigDecimal("0.10"));
        when(tariff.dShare()).thenReturn(new BigDecimal("0.5"));
        when(tariff.forecastFill(CARRIER)).thenReturn(new BigDecimal("0.25"));
        when(pickupPoints.findById(any())).thenReturn(Optional.empty());
    }

    JsonNode req(Map<String, Object> m) {
        return json.tree(json.write(m));
    }

    GeoPoint[] points() {
        ArgumentCaptor<GeoPoint> from = ArgumentCaptor.forClass(GeoPoint.class);
        ArgumentCaptor<GeoPoint> to = ArgumentCaptor.forClass(GeoPoint.class);
        verify(estimator, org.mockito.Mockito.atLeastOnce()).estimate(any(), anyInt(), from.capture(), to.capture(), any(), any());
        return new GeoPoint[]{from.getValue(), to.getValue()};
    }

    @Test
    void quoteFromAKnownWarehouseToCoordinatesIsStoredAndPriced() {
        UUID wh = UUID.randomUUID();
        PickupPointEn pp = new PickupPointEn();
        pp.setLat(53.43);
        pp.setLng(14.55);
        when(pickupPoints.findById(wh)).thenReturn(Optional.of(pp));

        Map<String, Object> r = service.quote(req(Map.of("sellerCompanyId", SELLER.toString(),
                "pickupWarehouseId", wh.toString(), "dropOff", Map.of("lat", 54.35, "lon", 18.65),
                "totalWeightKg", 400)));

        BigDecimal price = TariffCalculator.price(new BigDecimal("410.00"), new BigDecimal("0.10"), new BigDecimal("0.5"),
                new BigDecimal("0.25"));
        assertThat(r).containsEntry("priceNet", LogisticsEventPublisher.money(price))
                .containsEntry("soloCostNet", LogisticsEventPublisher.money(new BigDecimal("410.00")))
                .containsEntry("vehicleType", "VAN_3_5T").containsEntry("quoteSource", "GRAPHHOPPER")
                .containsEntry("matrixSource", "GRAPHHOPPER").containsEntry("km", 120.0)
                .containsEntry("transitMinutes", 175).containsEntry("depot", "SZZ")
                .containsEntry("validUntil", NOW.plus(Duration.ofMinutes(30)))
                .containsEntry("earliestDeliveryDate", "2026-11-30");
        GeoPoint[] p = points();
        assertThat(p[0]).isEqualTo(new GeoPoint(53.43, 14.55));
        assertThat(p[1]).isEqualTo(new GeoPoint(54.35, 18.65));

        ArgumentCaptor<DeliveryQuoteEn> saved = ArgumentCaptor.forClass(DeliveryQuoteEn.class);
        verify(quotes).save(saved.capture());
        DeliveryQuoteEn q = saved.getValue();
        assertThat(r).containsEntry("quoteId", q.getId());
        assertThat(q.getSellerCompanyId()).isEqualTo(SELLER);
        assertThat(q.getPriceNet()).isEqualByComparingTo(price);
        assertThat(q.getSoloCost()).isEqualByComparingTo("410.00");
        assertThat(q.getMinutes()).isEqualTo(175);
        assertThat(q.getValidUntil()).isEqualTo(NOW.plus(Duration.ofMinutes(30)));
        assertThat(json.tree(q.getBreakdown()).path("handlingUnits").asInt()).isEqualTo(1);
    }

    @Test
    void unknownPickupAndDropOffMakeAnEstimatedFallbackQuote() {
        clock.advance(Duration.ofHours(6));

        Map<String, Object> r = service.quote(req(Map.of("dropOff", Map.of("address", "gdzieś"),
                "lines", List.of(Map.of("weightKg", 100), Map.of("weightKg", 30.5)))));

        assertThat(r).containsEntry("quoteSource", "FALLBACK").containsEntry("matrixSource", "FALLBACK")
                .containsEntry("earliestDeliveryDate", "2026-12-01");
        GeoPoint[] p = points();
        assertThat(p[0]).isEqualTo(Gazetteer.POLAND_CENTRE);
        assertThat(p[1]).isEqualTo(Gazetteer.POLAND_CENTRE);
        @SuppressWarnings("unchecked")
        Map<String, Object> b = (Map<String, Object>) r.get("breakdown");
        assertThat(b).containsEntry("weightKg", 130.5).containsEntry("handlingUnits", 1);
    }

    @Test
    void dropOffFallsBackToTheLocationThenTheBuyersLastShipment() {
        UUID location = UUID.randomUUID();
        ShipmentEn atLocation = new ShipmentEn();
        atLocation.setDropoffLat(50.1);
        atLocation.setDropoffLng(20.1);
        when(shipments.findFirstByDropoffLocationIdOrderByCreatedAtDesc(location)).thenReturn(Optional.of(atLocation));
        PickupPointEn own = new PickupPointEn();
        own.setLat(51.0);
        own.setLng(17.0);
        when(pickupPoints.findByOwnerCompanyIdOrderByCode(SELLER)).thenReturn(List.of(own));

        Map<String, Object> r = service.quote(req(Map.of("sellerCompanyId", SELLER.toString(),
                "pickupWarehouseId", "not-a-uuid", "dropOff", Map.of("locationId", location.toString(), "lat", 1),
                "buyerCompanyId", BUYER.toString())));
        assertThat(r).containsEntry("quoteSource", "GRAPHHOPPER");
        GeoPoint[] p = points();
        assertThat(p[0]).isEqualTo(new GeoPoint(51.0, 17.0));
        assertThat(p[1]).isEqualTo(new GeoPoint(50.1, 20.1));

        ShipmentEn lastOfBuyer = new ShipmentEn();
        lastOfBuyer.setDropoffLat(52.5);
        lastOfBuyer.setDropoffLng(16.9);
        when(shipments.findFirstByBuyerCompanyIdOrderByCreatedAtDesc(BUYER)).thenReturn(Optional.of(lastOfBuyer));
        service.quote(req(Map.of("buyerCompanyId", BUYER.toString(), "dropOff", Map.of("lat", 54.0, "lng", 18.0))));
        assertThat(points()[1]).isEqualTo(new GeoPoint(54.0, 18.0));
        service.quote(req(Map.of("buyerCompanyId", BUYER.toString(), "dropOff", Map.of())));
        assertThat(points()[1]).isEqualTo(new GeoPoint(52.5, 16.9));
        service.quote(req(Map.of("dropOff", Map.of("address", "ul. Długa 1, 80-001 Gdańsk"))));
        assertThat(points()[1]).isEqualTo(new GeoPoint(54.3520, 18.6466));
    }

    @Test
    void breakdownSplitsTheSoloCostAndShowsMarginAndDiscount() {
        BigDecimal price = new BigDecimal("394.63");
        Map<String, Object> b = QuoteService.breakdown(estimate, 2, 512.34, new BigDecimal("0.10"),
                new BigDecimal("0.5"), new BigDecimal("0.25"), price);

        assertThat(b).containsEntry("vehicleType", "VAN_3_5T").containsEntry("handlingUnits", 2)
                .containsEntry("weightKg", 512.3).containsEntry("distanceKm", 120.0).containsEntry("driveMin", 100)
                .containsEntry("loadMin", 15).containsEntry("unloadMin", 10).containsEntry("checkInMin", 2)
                .containsEntry("breakMin", 45).containsEntry("totalMin", 175).containsEntry("withinDailyLimits", true)
                .containsEntry("margin", LogisticsEventPublisher.money(new BigDecimal("41.00")))
                .containsEntry("consolidationDiscount", LogisticsEventPublisher.money(new BigDecimal("56.37")));
        @SuppressWarnings("unchecked")
        Map<String, Object> solo = (Map<String, Object>) b.get("costSolo");
        assertThat(solo).containsEntry("fixed", LogisticsEventPublisher.money(new BigDecimal("120.00")))
                .containsEntry("distance", LogisticsEventPublisher.money(new BigDecimal("132.00")))
                .containsEntry("time", LogisticsEventPublisher.money(new BigDecimal("158.00")))
                .containsEntry("total", LogisticsEventPublisher.money(new BigDecimal("410.00")));
        @SuppressWarnings("unchecked")
        Map<String, Object> t = (Map<String, Object>) b.get("tariff");
        assertThat((BigDecimal) t.get("factor")).isEqualByComparingTo("0.9625");
    }

    @Test
    void weightOnlyLoad() {
        LoadResult parcel = QuoteService.loadByWeight(150);
        assertThat(parcel.units()).hasSize(1);
        assertThat(parcel.units().getFirst().kind()).isEqualTo(HuKind.PARCELS);

        LoadResult pallets = QuoteService.loadByWeight(1300);
        assertThat(pallets.units()).hasSize(3);
        assertThat(pallets.units()).allSatisfy(u -> {
            assertThat(u.kind()).isEqualTo(HuKind.EUR);
            assertThat(u.weightKg()).isEqualTo(433.3);
        });
    }

    @Test
    void zeroWeightIsQuotedAsOneKilogram() {
        service.quote(req(Map.of("totalWeightKg", 0)));
        ArgumentCaptor<LoadResult> load = ArgumentCaptor.forClass(LoadResult.class);
        verify(estimator).estimate(load.capture(), eq(1), any(), any(), any(), any());
        assertThat(load.getValue().weightKg()).isEqualTo(1.0);
    }
}
