package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Spec §5.13 and §14.7. */
class PurchaseVerdictsTest {

    @Test
    void example14_7() {
        assertThat(PurchaseVerdicts.ratio(900, 600)).isEqualTo(1.5);
        assertThat(PurchaseVerdicts.of(900, 600, 31.0, 18, ReplenishmentStatus.OK, false))
                .contains(PurchaseVerdict.TOO_MUCH);
    }

    @Test
    void verdictBranches() {
        // K > 1.25 but cover not above need -> balanced
        assertThat(PurchaseVerdicts.of(900, 600, 18.0, 18, ReplenishmentStatus.OK, false))
                .contains(PurchaseVerdict.BALANCED);
        // cover null counts as above any need
        assertThat(PurchaseVerdicts.of(900, 600, null, 18, ReplenishmentStatus.OK, false))
                .contains(PurchaseVerdict.TOO_MUCH);
        // K exactly 1.25 is not too much
        assertThat(PurchaseVerdicts.of(750, 600, 31.0, 18, ReplenishmentStatus.OK, false))
                .contains(PurchaseVerdict.BALANCED);
        // K < 0.8 and ORDER_NOW
        assertThat(PurchaseVerdicts.of(400, 600, 1.0, 18, ReplenishmentStatus.ORDER_NOW, false))
                .contains(PurchaseVerdict.TOO_LITTLE);
        // K < 0.8 and a zero day
        assertThat(PurchaseVerdicts.of(400, 600, 5.0, 18, ReplenishmentStatus.OK, true))
                .contains(PurchaseVerdict.TOO_LITTLE);
        // K < 0.8 but neither
        assertThat(PurchaseVerdicts.of(400, 600, 5.0, 18, ReplenishmentStatus.OK, false))
                .contains(PurchaseVerdict.BALANCED);
        // K exactly 0.8 is not too little
        assertThat(PurchaseVerdicts.of(480, 600, 1.0, 18, ReplenishmentStatus.ORDER_NOW, true))
                .contains(PurchaseVerdict.BALANCED);
        // ORDER_NOW with K in the middle
        assertThat(PurchaseVerdicts.of(600, 600, 1.0, 18, ReplenishmentStatus.ORDER_NOW, true))
                .contains(PurchaseVerdict.BALANCED);
        // sold 0, purchased > 0
        assertThat(PurchaseVerdicts.of(10, 0, 3.0, 18, ReplenishmentStatus.OK, false))
                .contains(PurchaseVerdict.TOO_MUCH);
        assertThat(PurchaseVerdicts.ratio(10, 0)).isNull();
        // both 0
        assertThat(PurchaseVerdicts.of(0, 0, null, 18, ReplenishmentStatus.OK, false)).isEqualTo(Optional.empty());
    }
}
