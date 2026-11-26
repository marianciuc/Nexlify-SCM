package com.marianciuc.nexifly.logistic.domain;

import java.time.Instant;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** T-LOG-01 (shipment FSM) and the trip FSM of vault 10 §3. */
class StateMachineTest {

    @ParameterizedTest
    @CsvSource({
            "DRAFT, APPROVED, true", "DRAFT, CANCELLED, true", "APPROVED, IN_PROGRESS, true",
            "APPROVED, CANCELLED, true", "IN_PROGRESS, COMPLETED, true", "IN_PROGRESS, CANCELLED, false",
            "DRAFT, IN_PROGRESS, false", "COMPLETED, IN_PROGRESS, false", "CANCELLED, APPROVED, false"})
    void tripTransitions(TripStatus from, TripStatus to, boolean allowed) {
        assertThat(TripEn.canTransition(from, to)).isEqualTo(allowed);
    }

    @Test
    void startedTripIsNotCancellable() {
        TripEn trip = new TripEn();
        trip.setNumber("TR-0412");
        trip.setStatus(TripStatus.IN_PROGRESS);

        assertThatThrownBy(() -> trip.transitionTo(TripStatus.CANCELLED))
                .isInstanceOf(DomainException.class)
                .extracting("code").isEqualTo("TRIP_NOT_CANCELLABLE");
    }

    @ParameterizedTest
    @CsvSource({
            "AWAITING_READINESS, READY_FOR_PLANNING, true", "READY_FOR_PLANNING, PLANNED, true",
            "PLANNED, READY_FOR_PLANNING, true", "PLANNED, PICKED_UP, true", "PICKED_UP, DELIVERED, true",
            "PICKED_UP, DELIVERY_FAILED, true", "DELIVERY_FAILED, READY_FOR_PLANNING, true",
            "PLANNED, CANCELLED, true", "PICKED_UP, CANCELLED, false", "DELIVERED, CANCELLED, false",
            "AWAITING_READINESS, PLANNED, false", "READY_FOR_PLANNING, DELIVERED, false"})
    void shipmentTransitions(ShipmentStatus from, ShipmentStatus to, boolean allowed) {
        assertThat(ShipmentEn.canTransition(from, to)).isEqualTo(allowed);
    }

    @Test
    void invalidShipmentTransitionIs409() {
        ShipmentEn s = new ShipmentEn();
        s.setNumber("DST/2026/11/0087");
        s.setStatus(ShipmentStatus.PICKED_UP);

        assertThatThrownBy(() -> s.transitionTo(ShipmentStatus.CANCELLED, Instant.now()))
                .isInstanceOf(DomainException.class)
                .extracting("code").isEqualTo("SHIPMENT_INVALID_TRANSITION");
    }
}
