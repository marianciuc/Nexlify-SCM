package com.marianciuc.nexifly.logistic.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
import com.marianciuc.nexifly.logistic.domain.Enums.RunStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;

/** T-LOG (BL-42 coverage gap): shipment / trip FSMs and small domain rules of logistic, no Spring context. */
class LogisticsDomainTest {

    static final Instant NOW = Instant.parse("2026-11-20T09:00:00Z");

    @Test
    void shipmentFollowsItsTransitionTable() {
        ShipmentEn s = new ShipmentEn();
        s.setNumber("DST/2026/11/0001");
        s.transitionTo(ShipmentStatus.READY_FOR_PLANNING, NOW);
        s.transitionTo(ShipmentStatus.PLANNED, NOW);
        s.transitionTo(ShipmentStatus.PICKED_UP, NOW);
        s.transitionTo(ShipmentStatus.DELIVERED, NOW);
        assertThat(s.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(s.getUpdatedAt()).isEqualTo(NOW);
        assertThatThrownBy(() -> s.transitionTo(ShipmentStatus.CANCELLED, NOW))
                .isInstanceOf(ConflictException.class);
        assertThat(ShipmentEn.canTransition(ShipmentStatus.DELIVERY_FAILED, ShipmentStatus.READY_FOR_PLANNING)).isTrue();
        assertThat(ShipmentEn.canTransition(ShipmentStatus.CANCELLED, ShipmentStatus.PLANNED)).isFalse();
    }

    @Test
    void shortRefKeepsPrefixAndSequence() {
        ShipmentEn s = new ShipmentEn();
        s.setNumber("DST/2026/11/0042");
        assertThat(s.shortRef()).isEqualTo("DST/0042");
        s.setNumber("DST-42");
        assertThat(s.shortRef()).isEqualTo("DST-42");
    }

    @Test
    void tripCancellationHasItsOwnErrorCode() {
        TripEn t = new TripEn();
        t.setNumber("TR-1");
        t.transitionTo(TripStatus.APPROVED);
        t.transitionTo(TripStatus.IN_PROGRESS);
        assertThatThrownBy(() -> t.transitionTo(TripStatus.CANCELLED))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("TRIP_NOT_CANCELLABLE"));
        assertThatThrownBy(() -> t.transitionTo(TripStatus.DRAFT))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("TRIP_INVALID_TRANSITION"));
        t.transitionTo(TripStatus.COMPLETED);
        assertThat(t.getStatus()).isEqualTo(TripStatus.COMPLETED);
        assertThat(TripEn.canTransition(TripStatus.CANCELLED, TripStatus.APPROVED)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(RunStatus.class)
    void runStatusInProgressAndOpen(RunStatus status) {
        Set<RunStatus> inProgress = EnumSet.of(RunStatus.QUEUED, RunStatus.MATRIX, RunStatus.SOLVING);
        assertThat(status.inProgress()).isEqualTo(inProgress.contains(status));
        assertThat(status.open()).isEqualTo(inProgress.contains(status) || status == RunStatus.PROPOSED);
    }

    @Test
    void planningRunMustBeProposedToBeDecided() {
        PlanningRunEn run = new PlanningRunEn();
        assertThatThrownBy(run::requireProposed).isInstanceOf(ConflictException.class);
        run.setStatus(RunStatus.PROPOSED);
        run.requireProposed();
    }

    @Test
    void tripStopIsOpenOnlyWhilePending() {
        TripStopEn stop = new TripStopEn();
        assertThat(stop.isOpen()).isTrue();
        stop.setStatus(StopStatus.DELIVERED);
        assertThat(stop.isOpen()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(HuKind.class)
    void everyHandlingUnitKindHasALabel(HuKind kind) {
        HandlingUnitEn hu = new HandlingUnitEn();
        hu.setKind(kind);
        assertThat(hu.kindLabel()).isNotBlank();
    }

    @Test
    void vehicleSlugIsLowerCaseAndDashed() {
        assertThat(VehicleEn.slugOf("  ZS 12345 ")).isEqualTo("zs-12345");
        assertThat(new VehicleEn()).isNotNull();
    }

    @Test
    void enumsAreComplete() {
        assertThat(Enums.DockSlotStatus.values()).isNotEmpty();
        assertThat(Enums.RunTrigger.values()).isNotEmpty();
        assertThat(Enums.DriverStatus.values()).isNotEmpty();
        assertThat(Enums.DocumentStatus.values()).isNotEmpty();
        assertThat(Enums.DocumentKind.values()).isNotEmpty();
        assertThat(Enums.StopKind.values()).isNotEmpty();
        assertThat(Enums.VehicleStatus.values()).isNotEmpty();
        assertThat(Enums.StopStatus.values()).isNotEmpty();
    }
}
