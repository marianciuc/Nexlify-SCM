package com.marianciuc.nexifly.logistic.courier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.common.NumberSequences;
import com.marianciuc.nexifly.logistic.courier.CarrierException.Kind;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.Address;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.LabelFormat;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ParcelRequest;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ProviderParcel;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.Receiver;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ServiceType;
import com.marianciuc.nexifly.logistic.courier.CourierShipmentEn.SourceType;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The failure, backoff and mapping branches of {@link CourierService} with a scripted carrier (no database). */
class CourierServiceTest {

    static final UUID SELLER = UUID.randomUUID();
    static final Receiver RECEIVER = new Receiver(null, "Jan", "Kowalski", "jan@example.pl", "600100200");

    /** Carrier whose answers a test scripts; counts calls. */
    static class Scripted implements SimulatableCarrier {
        String code = "FAKE";
        RuntimeException createError;
        RuntimeException statusError;
        RuntimeException labelError;
        RuntimeException cancelError;
        ProviderParcel status = new ProviderParcel("p1", "created", null);

        @Override public String code() { return code; }
        @Override public ProviderParcel createShipment(ParcelRequest r) {
            if (createError != null) throw createError;
            return new ProviderParcel("p1", "created", null);
        }
        @Override public ProviderParcel getStatus(String id) {
            if (statusError != null) throw statusError;
            return status;
        }
        @Override public byte[] getLabel(String id, LabelFormat f) {
            if (labelError != null) throw labelError;
            return new byte[] {1};
        }
        @Override public void cancel(String id) {
            if (cancelError != null) throw cancelError;
        }
        @Override public void simulate(String id, CourierStatus target) {
            throw new CarrierException(Kind.REJECTED, "no");
        }
    }

    final Scripted carrier = new Scripted();
    final MutableClock clock = new MutableClock(Instant.parse("2026-12-14T10:00:00Z"));
    CourierShipmentRepository repo = mock(CourierShipmentRepository.class);
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    CourierProperties props = new CourierProperties(new BigDecimal("2.50"), null, null,
            new CourierProperties.Poll(true, Duration.ofSeconds(10), 20, Duration.ofSeconds(30), Duration.ofMinutes(30), 5));
    CourierService service;
    CourierShipmentEn stored;

    @BeforeEach
    void setUp() {
        LogisticEntitlements ent = mock(LogisticEntitlements.class);
        when(ent.forCompany(any())).thenReturn(new EntitlementsPayload(SELLER, 1, "MAGAZYN", List.of("COURIERS"), List.of(), 3, 3, null)
                .toEntitlements());
        NumberSequences numbers = mock(NumberSequences.class);
        when(numbers.nextGlobal(anyString(), org.mockito.ArgumentMatchers.anyLong())).thenReturn(1L);
        when(repo.save(any())).thenAnswer(i -> stored = i.getArgument(0));
        when(repo.findById(any())).thenAnswer(i -> Optional.ofNullable(stored));
        service = new CourierService(repo, mock(ShipmentRepository.class), new CarrierRegistry(List.of(carrier), carrier), ent, numbers,
                mock(LogisticsEventPublisher.class), jdbc, new TransactionTemplate(mock(PlatformTransactionManager.class)), props, clock);
    }

    CourierService.Create manual() {
        return new CourierService.Create(SourceType.MANUAL, null, null, null, ServiceType.LOCKER, "A", 1000, RECEIVER, "KRA010", null,
                " ", null);
    }

    DomainException failure(Runnable r) {
        return (DomainException) catchThrowable(r);
    }

    static Throwable catchThrowable(Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            return t;
        }
        throw new AssertionError("no exception");
    }

    @Test
    void providerFailuresAreMappedToOneStatusPerCodeAndTheRowIsKeptAsFailed() {
        record Case(Kind kind, String code, int status) { }
        for (Case c : List.of(new Case(Kind.UNAVAILABLE, "COURIER_PROVIDER_UNAVAILABLE", 502),
                new Case(Kind.EMPTY_RESPONSE, "COURIER_PROVIDER_UNAVAILABLE", 502),
                new Case(Kind.TIMEOUT, "COURIER_PROVIDER_TIMEOUT", 504),
                new Case(Kind.REJECTED, "COURIER_PROVIDER_REJECTED", 422),
                new Case(Kind.NOT_READY, "COURIER_LABEL_NOT_READY", 409))) {
            carrier.createError = new CarrierException(c.kind(), "boom");
            DomainException e = failure(() -> service.create(SELLER, "a@b.pl", manual()));
            assertThat(e.getCode()).isEqualTo(c.code());
            assertThat(e.getHttpStatus().value()).isEqualTo(c.status());
            assertThat(stored.getStatus()).isEqualTo(CourierStatus.FAILED);
            assertThat(stored.getErrorCode()).isEqualTo(c.kind().name());
            assertThat(stored.getNextPollAt()).isNull();
        }
    }

    @Test
    void createStoresTheParcelAndSchedulesTheFirstPoll() {
        CourierShipmentEn en = service.create(SELLER, "a@b.pl", manual());
        assertThat(en.getProviderShipmentId()).isEqualTo("p1");
        assertThat(en.getNextPollAt()).isEqualTo(clock.instant().plusSeconds(5));
        assertThat(en.getReference()).isNull();
        assertThat(en.getWeightKg()).isEqualByComparingTo("1.00");
    }

    @Test
    void pollBacksOffExponentiallyAndStopsAfterTheLimit() {
        service.create(SELLER, "a@b.pl", manual());
        List<Duration> delays = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            clock.advance(Duration.ofHours(1));
            service.pollOne(stored.getId(), false);
            delays.add(stored.getNextPollAt() == null ? null : Duration.between(clock.instant(), stored.getNextPollAt()));
        }
        // the unchanged answer "created": 1x, 2x, 4x, 8x of the 30 s base, then (5 attempts) polling stops
        assertThat(delays.subList(0, 3)).containsExactly(Duration.ofSeconds(60), Duration.ofSeconds(120), Duration.ofSeconds(240));
        assertThat(delays.get(3)).isEqualTo(Duration.ofSeconds(480));
        service.pollOne(stored.getId(), false);
        assertThat(stored.getNextPollAt()).as("attempts exhausted").isNull();
        assertThat(stored.getStatus()).isEqualTo(CourierStatus.CREATED);
    }

    @Test
    void aChangeResetsTheBackoffAndTheDelayIsCapped() {
        service.create(SELLER, "a@b.pl", manual());
        stored.setPollAttempts(3);
        carrier.status = new ProviderParcel("p1", "confirmed", "T1");
        service.pollOne(stored.getId(), false);
        assertThat(stored.getStatus()).isEqualTo(CourierStatus.LABEL_READY);
        assertThat(stored.getTrackingNumber()).isEqualTo("T1");
        assertThat(stored.getPollAttempts()).isZero();
        assertThat(Duration.between(clock.instant(), stored.getNextPollAt())).isEqualTo(Duration.ofSeconds(30));
        // a carrier status we do not map is stored but changes nothing else
        carrier.status = new ProviderParcel("p1", "undelivered_wrong_address", "T1");
        service.pollOne(stored.getId(), false);
        assertThat(stored.getStatus()).isEqualTo(CourierStatus.LABEL_READY);
        assertThat(stored.getProviderStatus()).isEqualTo("undelivered_wrong_address");
        // the cap: max-delay 30 min
        stored.setPollAttempts(4);
        carrier.status = new ProviderParcel("p1", "undelivered_wrong_address", "T1");
        CourierProperties wide = new CourierProperties(new BigDecimal("2.50"), null, null,
                new CourierProperties.Poll(true, Duration.ofSeconds(10), 20, Duration.ofMinutes(20), Duration.ofMinutes(30), 50));
        service = new CourierService(repo, mock(ShipmentRepository.class), new CarrierRegistry(List.of(carrier), carrier),
                mock(LogisticEntitlements.class), mock(NumberSequences.class), mock(LogisticsEventPublisher.class), jdbc,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), wide, clock);
        service.pollOne(stored.getId(), false);
        assertThat(Duration.between(clock.instant(), stored.getNextPollAt())).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void aFailingPollIsCountedAndSurfacedOnlyOnAManualRefresh() {
        service.create(SELLER, "a@b.pl", manual());
        carrier.statusError = new CarrierException(Kind.TIMEOUT, "slow");
        service.pollOne(stored.getId(), false);
        assertThat(stored.getErrorCode()).isEqualTo("TIMEOUT");
        assertThat(stored.getPollAttempts()).isEqualTo(1);
        assertThat(failure(() -> service.pollOne(stored.getId(), true)).getCode()).isEqualTo("COURIER_PROVIDER_TIMEOUT");
        carrier.statusError = null;
        carrier.status = new ProviderParcel("p1", "delivered", "T");
        service.pollOne(stored.getId(), false);
        assertThat(stored.getStatus()).isEqualTo(CourierStatus.DELIVERED);
        assertThat(stored.getErrorCode()).isNull();
        assertThat(stored.getNextPollAt()).isNull();
        service.pollOne(stored.getId(), false); // ended: no call, no change
        service.pollOne(UUID.randomUUID(), false);
    }

    @Test
    void cancelMapsCarrierRefusalToConflictAndOutageToBadGateway() {
        service.create(SELLER, "a@b.pl", manual());
        when(repo.findByIdAndSellerCompanyId(any(), any())).thenAnswer(i -> Optional.of(stored));
        carrier.cancelError = new CarrierException(Kind.REJECTED, "invalid_action");
        assertThat(failure(() -> service.cancel(SELLER, stored.getId())).getCode()).isEqualTo("COURIER_INVALID_STATE");
        carrier.cancelError = new CarrierException(Kind.UNAVAILABLE, "down");
        assertThat(failure(() -> service.cancel(SELLER, stored.getId())).getHttpStatus().value()).isEqualTo(502);
        carrier.cancelError = null;
        assertThat(service.cancel(SELLER, stored.getId()).getStatus()).isEqualTo(CourierStatus.CANCELLED);
        assertThat(failure(() -> service.cancel(SELLER, stored.getId())).getCode()).isEqualTo("COURIER_INVALID_STATE");
    }

    @Test
    void labelErrorsAndStates() {
        service.create(SELLER, "a@b.pl", manual());
        when(repo.findByIdAndSellerCompanyId(any(), any())).thenAnswer(i -> Optional.of(stored));
        // still "created" at the carrier: the label waits
        assertThat(failure(() -> service.label(SELLER, stored.getId(), LabelFormat.PDF)).getCode()).isEqualTo("COURIER_LABEL_NOT_READY");
        carrier.status = new ProviderParcel("p1", "confirmed", "T1");
        carrier.labelError = new CarrierException(Kind.NOT_READY, "not yet");
        assertThat(failure(() -> service.label(SELLER, stored.getId(), LabelFormat.PDF)).getHttpStatus().value()).isEqualTo(409);
        carrier.labelError = new CarrierException(Kind.TIMEOUT, "slow");
        assertThat(failure(() -> service.label(SELLER, stored.getId(), LabelFormat.PDF)).getHttpStatus().value()).isEqualTo(504);
        carrier.labelError = null;
        assertThat(service.label(SELLER, stored.getId(), LabelFormat.ZPL).filename()).endsWith(".zpl").startsWith("label-KU-");
    }

    @Test
    void simulationOnlyForTheTestCarrierAndOnlyWhileTheParcelMoves() {
        service.create(SELLER, "a@b.pl", manual());
        when(repo.findByIdAndSellerCompanyId(any(), any())).thenAnswer(i -> Optional.of(stored));
        assertThat(failure(() -> service.simulate(SELLER, stored.getId(), CourierStatus.DELIVERED)).getCode())
                .isEqualTo("COURIER_SOURCE_INVALID");
        stored.setProvider("INPOST");
        assertThat(failure(() -> service.simulate(SELLER, stored.getId(), CourierStatus.DELIVERED)).getCode())
                .as("INPOST is not registered here").isEqualTo("COURIER_SIMULATION_UNAVAILABLE");
        // a parcel of a carrier that is not configured cannot be read or cancelled
        assertThat(failure(() -> service.cancel(SELLER, stored.getId())).getCode()).isEqualTo("COURIER_PROVIDER_UNAVAILABLE");
        stored.setProvider("FAKE");
        stored.setStatus(CourierStatus.DELIVERED);
        assertThat(failure(() -> service.simulate(SELLER, stored.getId(), CourierStatus.DELIVERED)).getCode()).isEqualTo("COURIER_INVALID_STATE");
    }

    @Test
    void pollDueSurvivesAFailingParcel() {
        UUID a = UUID.randomUUID();
        when(repo.dueForPoll(any(), any())).thenReturn(List.of(a));
        when(repo.findById(a)).thenThrow(new IllegalStateException("db down"));
        assertThat(service.pollDue()).isEqualTo(1);
    }

    @Test
    void sourceShapeIsChecked() {
        Address address = new Address("Street", "1", "City", "00-001");
        assertThatThrownBy(() -> service.create(SELLER, "a", new CourierService.Create(SourceType.MANUAL, null, null, null,
                ServiceType.LOCKER, "A", 1000, RECEIVER, null, null, null, null))).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.create(SELLER, "a", new CourierService.Create(SourceType.MANUAL, null, null, null,
                ServiceType.COURIER, "A", 1000, RECEIVER, null, null, null, null))).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.create(SELLER, "a", new CourierService.Create(SourceType.ORDER, null, null, null,
                ServiceType.COURIER, "A", 1000, RECEIVER, null, address, null, null))).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.create(SELLER, "a", new CourierService.Create(SourceType.SALES_ORDER, null, null, null,
                ServiceType.COURIER, "A", 1000, RECEIVER, null, address, null, null))).isInstanceOf(DomainException.class);
    }
}
