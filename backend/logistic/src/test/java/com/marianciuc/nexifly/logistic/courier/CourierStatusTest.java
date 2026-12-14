package com.marianciuc.nexifly.logistic.courier;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** WS-7 spec §5.3: mapping of ShipX statuses and the forward-only rule. */
class CourierStatusTest {

    @ParameterizedTest
    @CsvSource({"created,CREATED", "offers_prepared,CREATED", "offer_selected,CREATED", "confirmed,LABEL_READY",
            "dispatched_by_sender,IN_TRANSIT", "collected_from_sender,IN_TRANSIT", "taken_by_courier,IN_TRANSIT",
            "adopted_at_source_branch,IN_TRANSIT", "sent_from_source_branch,IN_TRANSIT", "adopted_at_sorting_center,IN_TRANSIT",
            "out_for_delivery,OUT_FOR_DELIVERY", "ready_to_pickup,READY_FOR_PICKUP", "avizo,READY_FOR_PICKUP",
            "delivered,DELIVERED", "returned_to_sender,RETURNED", "canceled,CANCELLED", "CANCELLED,CANCELLED",
            " Delivered ,DELIVERED"})
    void mapsShipXStatuses(String raw, CourierStatus expected) {
        assertThat(CourierStatus.fromProvider(raw)).isEqualTo(expected);
    }

    @Test
    void unknownOrEmptyStatusMapsToNothing() {
        assertThat(CourierStatus.fromProvider(null)).isNull();
        assertThat(CourierStatus.fromProvider("  ")).isNull();
        assertThat(CourierStatus.fromProvider("undelivered_wrong_address")).isNull();
        assertThat(CourierStatus.fromProvider("rejected_by_receiver")).isNull();
    }

    @Test
    void onlyMovesForwardAndEndedStatesAreFinal() {
        assertThat(CourierStatus.CREATED.canMoveTo(CourierStatus.LABEL_READY)).isTrue();
        assertThat(CourierStatus.IN_TRANSIT.canMoveTo(CourierStatus.LABEL_READY)).isFalse();
        assertThat(CourierStatus.IN_TRANSIT.canMoveTo(CourierStatus.IN_TRANSIT)).isFalse();
        assertThat(CourierStatus.IN_TRANSIT.canMoveTo(null)).isFalse();
        assertThat(CourierStatus.READY_FOR_PICKUP.canMoveTo(CourierStatus.DELIVERED)).isTrue();
        assertThat(CourierStatus.READY_FOR_PICKUP.canMoveTo(CourierStatus.RETURNED)).isTrue();
        for (CourierStatus ended : new CourierStatus[] {CourierStatus.DELIVERED, CourierStatus.RETURNED, CourierStatus.CANCELLED,
                CourierStatus.FAILED}) {
            assertThat(ended.terminal()).isTrue();
            assertThat(ended.canMoveTo(CourierStatus.CANCELLED)).isFalse();
        }
        assertThat(CourierStatus.CREATED.terminal()).isFalse();
    }
}
