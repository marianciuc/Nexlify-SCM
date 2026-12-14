package com.marianciuc.nexifly.inventory.fulfilment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.marianciuc.nexifly.commons.error.ConflictException;
import org.junit.jupiter.api.Test;

class FsmTest {

    @Test
    void fulfilmentQueueMachine() {
        assertThat(FulfilmentFsm.canMove(FulfilmentOrder.Status.PAID, FulfilmentOrder.Status.IN_PROCESSING)).isTrue();
        assertThat(FulfilmentFsm.canMove(FulfilmentOrder.Status.IN_PROCESSING,
                FulfilmentOrder.Status.READY_FOR_PLANNING)).isTrue();
        assertThat(FulfilmentFsm.canMove(FulfilmentOrder.Status.PAID,
                FulfilmentOrder.Status.READY_FOR_PLANNING)).isFalse();
        assertThatThrownBy(() -> FulfilmentFsm.require(FulfilmentOrder.Status.READY_FOR_PLANNING,
                FulfilmentOrder.Status.IN_PROCESSING))
                .hasFieldOrPropertyWithValue("code", "ORDER_INVALID_TRANSITION");
    }

    @Test
    void shortNameAndCutoff() {
        assertThat(FulfilmentService.shortName("Folia stretch 23 µm, 500 mm, 2,4 kg")).isEqualTo("Folia stretch");
        assertThat(FulfilmentService.shortName("Taśma")).isEqualTo("Taśma");
        // delivery Monday 2026-11-30 08:00 Warsaw → cut-off Friday 2026-11-27 14:00 Warsaw (13:00Z)
        assertThat(FulfilmentService.cutoffFor(java.time.Instant.parse("2026-11-30T07:00:00Z")))
                .isEqualTo(java.time.Instant.parse("2026-11-27T13:00:00Z"));
    }
}
