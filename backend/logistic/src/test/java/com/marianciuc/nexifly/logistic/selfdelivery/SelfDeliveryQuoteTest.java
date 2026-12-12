package com.marianciuc.nexifly.logistic.selfdelivery;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.carrier.FleetAudit;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.SellerOffers.SellerOffer;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.routing.RoutingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** WS-6 §14.1: the seller's own delivery as an offer of the quote. The matrix is stubbed (depot → KRK1 0 km → point 8.4 km). */
class SelfDeliveryQuoteTest {

    static final UUID SELLER = UUID.randomUUID();
    static final UUID WAREHOUSE = UUID.randomUUID();
    static final GeoPoint SKLEP_KRAKOW = new GeoPoint(50.0700, 19.9600);
    static final GeoPoint GDANSK = new GeoPoint(54.3721, 18.6738);

    final SelfDeliveryRepository settings = mock(SelfDeliveryRepository.class);
    final DepotRepository depots = mock(DepotRepository.class);
    final PickupPointRepository pickupPoints = mock(PickupPointRepository.class);
    final RoutingService routing = mock(RoutingService.class);
    final LogisticEntitlements entitlements = mock(LogisticEntitlements.class);
    final SelfDeliveryService service = new SelfDeliveryService(settings, depots, mock(VehicleRepository.class),
            mock(DriverRepository.class), pickupPoints, routing, entitlements, mock(FleetAudit.class),
            mock(com.marianciuc.nexifly.logistic.domain.repo.DeliveryQuoteRepository.class), null,
            new MutableClock(Instant.parse("2026-12-08T09:00:00Z")));

    SelfDeliverySettingsEn row;

    @BeforeEach
    void setUp() {
        row = new SelfDeliverySettingsEn();
        row.setCarrierCompanyId(SELLER);
        row.setEnabled(true);
        row.setDepotCode("KRK");
        row.setRadiusKm(50);
        row.setBasePriceNet(new BigDecimal("60.00"));
        row.setPricePerKmNet(new BigDecimal("2.20"));
        row.setLeadDays(1);
        when(settings.findById(SELLER)).thenReturn(Optional.of(row));
        when(entitlements.transportEnabled(SELLER)).thenReturn(true);
        DepotEn depot = new DepotEn();
        depot.setCode("KRK");
        depot.setLat(50.0275);
        depot.setLng(20.0167);
        when(depots.findByCarrierCompanyIdAndCode(SELLER, "KRK")).thenReturn(Optional.of(depot));
        PickupPointEn pp = new PickupPointEn();
        pp.setWarehouseId(WAREHOUSE);
        pp.setOwnerCompanyId(SELLER);
        pp.setCompanyName("Mega-Trade");
        pp.setLat(50.0275);
        pp.setLng(20.0167);
        when(pickupPoints.findById(WAREHOUSE)).thenReturn(Optional.of(pp));
        matrixKm(8.4);
    }

    /** depot → KRK1 is 0 km (same address), KRK1 → drop-off is {@code km}. */
    void matrixKm(double km) {
        double[][] d = {{0, 0, km * 1000}, {0, 0, km * 1000}, {km * 1000, km * 1000, 0}};
        double[][] t = {{0, 0, km * 60}, {0, 0, km * 60}, {km * 60, km * 60, 0}};
        when(routing.matrix(eq("car"), any())).thenReturn(new DistanceMatrix(d, t, MatrixSource.GRAPHHOPPER));
    }

    @Test
    void example14_1InsideZone() {
        double straight = GeoPoint.haversineMeters(new GeoPoint(50.0275, 20.0167), SKLEP_KRAKOW) / 1000;
        assertThat(straight).isCloseTo(6.22, org.assertj.core.data.Offset.offset(0.05));

        Optional<SellerOffer> offer = service.offer(SELLER, WAREHOUSE, SKLEP_KRAKOW);

        assertThat(offer).hasValueSatisfying(o -> {
            assertThat(o.priceNet()).isEqualByComparingTo("78.48");
            assertThat(o.priceNet().scale()).isEqualTo(2);
            assertThat(o.km()).isEqualByComparingTo("8.4");
            assertThat(o.companyName()).isEqualTo("Mega-Trade");
            assertThat(o.depotCode()).isEqualTo("KRK");
            assertThat(o.leadDays()).isEqualTo(1);
        });
    }

    @Test
    void example14_1GdanskOutside() {
        double straight = GeoPoint.haversineMeters(new GeoPoint(50.0275, 20.0167), GDANSK) / 1000;
        assertThat(straight).isBetween(480.0, 500.0);

        assertThat(service.offer(SELLER, WAREHOUSE, GDANSK)).isEmpty();
    }

    @Test
    void radiusBoundaryInclusive() {
        row.setRadiusKm(10);
        GeoPoint depot = new GeoPoint(50.0275, 20.0167);
        // Same meridian: the straight line is exactly 10 km (to the metre).
        GeoPoint onTheEdge = new GeoPoint(depot.lat() + Math.toDegrees(10.0 / 6371.0), depot.lng());
        assertThat(Math.round(GeoPoint.haversineMeters(depot, onTheEdge))).isEqualTo(10_000L);
        GeoPoint justOutside = new GeoPoint(depot.lat() + Math.toDegrees(10.2 / 6371.0), depot.lng());

        assertThat(service.offer(SELLER, WAREHOUSE, onTheEdge)).isPresent();
        assertThat(service.offer(SELLER, WAREHOUSE, justOutside)).isEmpty();
    }

    @Test
    void withoutModuleNoOffer() {
        when(entitlements.transportEnabled(SELLER)).thenReturn(false);

        assertThat(service.offer(SELLER, WAREHOUSE, SKLEP_KRAKOW)).isEmpty();
    }

    @Test
    void disabledNoOffer() {
        row.setEnabled(false);

        assertThat(service.offer(SELLER, WAREHOUSE, SKLEP_KRAKOW)).isEmpty();
        assertThat(service.offer(UUID.randomUUID(), WAREHOUSE, SKLEP_KRAKOW)).as("no settings row").isEmpty();
        assertThat(service.offer(null, WAREHOUSE, SKLEP_KRAKOW)).isEmpty();
    }

    @Test
    void priceRoundsHalfUp() {
        matrixKm(8.405);

        assertThat(service.offer(SELLER, WAREHOUSE, SKLEP_KRAKOW)).hasValueSatisfying(
                o -> assertThat(o.priceNet()).as("60.00 + 2.20 × 8.405 = 78.491").isEqualByComparingTo("78.49"));
    }

    @Test
    void depotMissingNoOffer() {
        when(depots.findByCarrierCompanyIdAndCode(SELLER, "KRK")).thenReturn(Optional.empty());

        assertThat(service.offer(SELLER, WAREHOUSE, SKLEP_KRAKOW)).isEmpty();
    }

    @Test
    void unknownWarehouseFallsBackToTheSellersFirstPickupPointOrTheDepotLeg() {
        PickupPointEn own = new PickupPointEn();
        own.setOwnerCompanyId(SELLER);
        own.setCompanyName("Mega-Trade");
        own.setLat(50.0275);
        own.setLng(20.0167);
        when(pickupPoints.findByOwnerCompanyIdOrderByCode(SELLER)).thenReturn(List.of(own));

        assertThat(service.offer(SELLER, UUID.randomUUID(), SKLEP_KRAKOW)).hasValueSatisfying(
                o -> assertThat(o.companyName()).isEqualTo("Mega-Trade"));
    }
}
