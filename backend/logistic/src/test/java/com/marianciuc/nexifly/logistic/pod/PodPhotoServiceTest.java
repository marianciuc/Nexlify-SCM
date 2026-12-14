package com.marianciuc.nexifly.logistic.pod;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PoD photos: upload rules (driver, stop, type by signature, size, count) and read access (parties, carrier, 403). */
class PodPhotoServiceTest {

    private static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final CarrierScope SCOPE = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);
    private static final UUID BUYER = UUID.randomUUID();
    private static final UUID SELLER = UUID.randomUUID();
    private static final UUID STRANGER = UUID.randomUUID();
    private static final UUID DRIVER_USER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");

    private final PodPhotoStore store = mock(PodPhotoStore.class);
    private final TripStopRepository stops = mock(TripStopRepository.class);
    private final TripRepository trips = mock(TripRepository.class);
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final DriverRepository drivers = mock(DriverRepository.class);
    private final Json json = new Json(JsonMapper.builder().build());
    private PodPhotoService service;

    private final DriverEn driver = new DriverEn();
    private final TripEn trip = new TripEn();
    private final TripStopEn stop = new TripStopEn();
    private final ShipmentEn shipment = new ShipmentEn();

    @BeforeEach
    void setUp() {
        service = new PodPhotoService(store, new PodPhotoProperties(1024L, 3, null, Duration.ofDays(90)), stops, trips,
                shipments, drivers, json,
                Clock.fixed(NOW, ZoneOffset.UTC));
        driver.setId(UUID.randomUUID());
        driver.setUserId(DRIVER_USER);
        driver.setCarrierCompanyId(CARRIER);
        trip.setCarrierCompanyId(CARRIER);
        shipment.setCarrierCompanyId(CARRIER);
        trip.setId(UUID.randomUUID());
        trip.setNumber("TR-0999");
        trip.setDriverId(driver.getId());
        trip.setStatus(TripStatus.IN_PROGRESS);
        shipment.setId(UUID.randomUUID());
        shipment.setNumber("DST/2026/11/0999");
        shipment.setBuyerCompanyId(BUYER);
        shipment.setSellerCompanyId(SELLER);
        shipment.setStatus(ShipmentStatus.PICKED_UP);
        shipment.setTripId(trip.getId());
        stop.setId(UUID.randomUUID());
        stop.setTripId(trip.getId());
        stop.setKind(StopKind.DELIVERY);
        stop.setStatus(StopStatus.PENDING);
        stop.setShipmentIds(json.write(List.of(shipment.getId().toString())));
        when(drivers.findByUserId(DRIVER_USER)).thenReturn(Optional.of(driver));
        when(stops.findById(stop.getId())).thenReturn(Optional.of(stop));
        when(trips.findById(trip.getId())).thenReturn(Optional.of(trip));
        when(shipments.findByIdIn(any())).thenReturn(List.of(shipment));
        when(store.save(any(), any(), anyString(), any(), any(), any())).thenAnswer(inv -> new PodPhotoStore.PhotoMeta(
                UUID.randomUUID(), inv.getArgument(1), 1, inv.getArgument(2), ((byte[]) inv.getArgument(4)).length,
                "ab", NOW));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void as(UUID user, UUID company, String... roles) {
        SecurityContextHolder.getContext().setAuthentication(TestJwts.authentication(user, company, Set.of(roles), Set.of()));
    }

    private static MultipartFile file(byte[] bytes, String declared) {
        return new MockMultipartFile("file", "photo.bin", declared, bytes);
    }

    private static HttpStatus status(Throwable e) {
        return ((DomainException) e).getHttpStatus();
    }

    @Test
    void driverUploadsAJpegTheTypeComesFromTheSignature() {
        as(DRIVER_USER, CARRIER, "DRIVER");

        List<PodPhotoService.PodPhoto> saved = service.upload(SCOPE, stop.getId(),
                List.of(file(ImageSignatureTest.JPEG, "application/octet-stream")), null);

        assertThat(saved).singleElement().satisfies(p -> {
            assertThat(p.contentType()).isEqualTo("image/jpeg");
            assertThat(p.url()).startsWith("/api/v1/logistics/pod/photos/");
        });
        verify(store).save(eq(trip.getId()), eq(stop.getId()), eq("image/jpeg"), eq("photo.bin"), any(),
                eq(DRIVER_USER));
    }

    @Test
    void afterDeliveryThePodSummaryCountsTheStoredPhotos() {
        as(DRIVER_USER, CARRIER, "DRIVER");
        stop.setStatus(StopStatus.DELIVERED);
        stop.setPod(json.write(java.util.Map.of("podId", "p1", "signerName", "Jan", "photos", 0)));
        when(store.count(stop.getId())).thenReturn(0, 2);

        service.upload(SCOPE, stop.getId(), List.of(file(ImageSignatureTest.PNG, "image/png"),
                file(ImageSignatureTest.WEBP, "image/webp")), null);

        assertThat(json.tree(stop.getPod()).path("photos").asInt()).isEqualTo(2);
        assertThat(json.tree(stop.getPod()).path("signerName").asString()).isEqualTo("Jan");
    }

    @Test
    void rejectsNonImagesOversizedFilesAndTooManyPhotos() {
        as(DRIVER_USER, CARRIER, "DRIVER");

        assertThatThrownBy(() -> service.upload(SCOPE, stop.getId(), List.of(file("%PDF-1.7".getBytes(), "image/jpeg")), null))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("POD_PHOTO_TYPE_NOT_ALLOWED"))
                .satisfies(e -> assertThat(status(e)).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        byte[] big = new byte[2048];
        System.arraycopy(ImageSignatureTest.JPEG, 0, big, 0, ImageSignatureTest.JPEG.length);
        assertThatThrownBy(() -> service.upload(SCOPE, stop.getId(), List.of(file(big, "image/jpeg")), null))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("POD_PHOTO_TOO_LARGE"))
                .satisfies(e -> assertThat(status(e)).isEqualTo(HttpStatus.CONTENT_TOO_LARGE));
        assertThatThrownBy(() -> service.upload(SCOPE, stop.getId(), List.of(file(new byte[0], "image/jpeg")), null))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("POD_PHOTO_EMPTY"));
        when(store.count(stop.getId())).thenReturn(3);
        assertThatThrownBy(() -> service.upload(SCOPE, stop.getId(), List.of(file(ImageSignatureTest.JPEG, "image/jpeg")), null))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("POD_PHOTO_LIMIT_EXCEEDED"));
        assertThatThrownBy(() -> service.upload(SCOPE, stop.getId(), List.of(), null))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("POD_PHOTO_REQUIRED"));
        verify(store, never()).save(any(), any(), anyString(), any(), any(), any());
    }

    @Test
    void uploadNeedsTheAssignedDriverAStartedTripAndAnOpenDeliveryStop() {
        as(UUID.randomUUID(), CARRIER, "DRIVER");
        assertThatThrownBy(() -> service.upload(SCOPE, stop.getId(), List.of(file(ImageSignatureTest.JPEG, "image/jpeg")), null))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("DRIVER_NOT_FOUND"));

        as(DRIVER_USER, CARRIER, "DRIVER");
        trip.setDriverId(UUID.randomUUID());
        assertThatThrownBy(() -> service.upload(SCOPE, stop.getId(), List.of(file(ImageSignatureTest.JPEG, "image/jpeg")), null))
                .satisfies(e -> assertThat(status(e)).isEqualTo(HttpStatus.NOT_FOUND));
        trip.setDriverId(driver.getId());

        trip.setStatus(TripStatus.APPROVED);
        assertThatThrownBy(() -> service.upload(SCOPE, stop.getId(), List.of(file(ImageSignatureTest.JPEG, "image/jpeg")), null))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("TRIP_NOT_STARTED"));
        trip.setStatus(TripStatus.IN_PROGRESS);

        stop.setStatus(StopStatus.DELIVERY_FAILED);
        assertThatThrownBy(() -> service.upload(SCOPE, stop.getId(), List.of(file(ImageSignatureTest.JPEG, "image/jpeg")), null))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("POD_STOP_CLOSED"));
        stop.setKind(StopKind.PICKUP);
        assertThatThrownBy(() -> service.upload(SCOPE, stop.getId(), List.of(file(ImageSignatureTest.JPEG, "image/jpeg")), null))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("POD_PHOTO_NOT_DELIVERY_STOP"));
    }

    @Test
    void buyerSellerCarrierAndModeratorReadOthersGet403() {
        PodPhotoStore.PhotoMeta meta = new PodPhotoStore.PhotoMeta(UUID.randomUUID(), stop.getId(), 1, "image/png", 12,
                "ab", NOW);
        when(store.list(List.of(stop.getId()))).thenReturn(List.of(meta));
        when(store.meta(meta.id())).thenReturn(Optional.of(meta));
        when(store.load(meta.id())).thenReturn(Optional.of(new PodPhotoStore.Photo(meta, ImageSignatureTest.PNG)));

        for (UUID company : List.of(BUYER, SELLER)) {
            as(UUID.randomUUID(), company, "PURCHASER");
            assertThat(service.ofStop(stop.getId())).hasSize(1);
            assertThat(service.download(meta.id()).content()).isEqualTo(ImageSignatureTest.PNG);
        }
        as(UUID.randomUUID(), CARRIER, "LOGISTICS_PLANNER");
        assertThat(service.ofStop(stop.getId())).hasSize(1);
        as(UUID.randomUUID(), UUID.randomUUID(), "PLATFORM_MODERATOR");
        assertThat(service.download(meta.id()).meta().contentType()).isEqualTo("image/png");
        as(DRIVER_USER, CARRIER, "DRIVER");
        assertThat(service.ofStop(stop.getId())).hasSize(1);

        as(UUID.randomUUID(), STRANGER, "PURCHASER");
        assertThatThrownBy(() -> service.download(meta.id()))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("POD_ACCESS_DENIED"))
                .satisfies(e -> assertThat(status(e)).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.ofStop(stop.getId()))
                .satisfies(e -> assertThat(status(e)).isEqualTo(HttpStatus.FORBIDDEN));
        // a driver of another trip of the carrier is no party either
        as(UUID.randomUUID(), CARRIER, "DRIVER");
        assertThatThrownBy(() -> service.ofStop(stop.getId()))
                .satisfies(e -> assertThat(status(e)).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void orderViewListsTheDeliveryStopsOfTheOrder() {
        UUID orderId = UUID.randomUUID();
        shipment.setOrderId(orderId);
        stop.setStatus(StopStatus.DELIVERED);
        stop.setPod(json.write(java.util.Map.of("signerName", "Jan", "signedAt", NOW.toString(), "photos", 1)));
        when(shipments.findByOrderIdOrderByCreatedAt(orderId)).thenReturn(List.of(shipment));
        when(stops.findByTripIdOrderBySeq(trip.getId())).thenReturn(List.of(stop));
        when(store.list(List.of(stop.getId()))).thenReturn(List.of(new PodPhotoStore.PhotoMeta(UUID.randomUUID(),
                stop.getId(), 1, "image/jpeg", 10, "ab", NOW)));

        as(UUID.randomUUID(), BUYER, "PURCHASER");
        assertThat(service.ofOrder(orderId)).singleElement().satisfies(s -> {
            assertThat(s.tripNumber()).isEqualTo("TR-0999");
            assertThat(s.signerName()).isEqualTo("Jan");
            assertThat(s.shipmentNumbers()).containsExactly("DST/2026/11/0999");
            assertThat(s.photos()).hasSize(1);
        });
        as(UUID.randomUUID(), STRANGER, "PURCHASER");
        assertThatThrownBy(() -> service.ofOrder(orderId))
                .satisfies(e -> assertThat(status(e)).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.ofOrder(UUID.randomUUID()))
                .satisfies(e -> assertThat(status(e)).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void retentionDeletesOldPhotos() {
        when(store.deleteOlderThan(NOW.minus(Duration.ofDays(90)))).thenReturn(4);
        service.purgeExpired();
        verify(store).deleteOlderThan(NOW.minus(Duration.ofDays(90)));
    }
}
