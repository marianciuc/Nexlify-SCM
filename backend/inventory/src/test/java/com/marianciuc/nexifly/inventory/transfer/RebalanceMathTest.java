package com.marianciuc.nexifly.inventory.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import com.marianciuc.nexifly.inventory.transfer.RebalanceMath.Packing;
import com.marianciuc.nexifly.inventory.transfer.RebalanceMath.Side;
import com.marianciuc.nexifly.inventory.transfer.RebalanceMath.Thresholds;
import org.junit.jupiter.api.Test;

/** T-SRC-04: vault 39 §4.4 example (glue, POZ1 ← SZC1). */
class RebalanceMathTest {

    private static final Thresholds T = new Thresholds(7, 21, 14);
    private static final Side DONOR = new Side(1200, 30, 1200);      // SZC1 cover 40
    private static final Side RECIPIENT = new Side(80, 20, 80);      // POZ1 cover 4
    private static final Packing PALLET_40 = new Packing(40, 10);
    private static final BigDecimal MARGIN = new BigDecimal("3.10"); // 17,90 − 14,80

    @Test
    void backhaulProposalMatchesTheSpecExample() {
        var result = RebalanceMath.evaluate(DONOR, RECIPIENT, 0, T, PALLET_40, 10, MARGIN,
                q -> TransferPricing.price(new BigDecimal("101.50")));
        assertThat(result).isPresent();
        assertThat(result.get().quantity()).isEqualTo(200);
        assertThat(result.get().benefit()).isEqualByComparingTo("372.00");
        assertThat(result.get().price()).isEqualByComparingTo("150.00");
        assertThat(result.get().coverTo()).isEqualTo(4.0);
        assertThat(result.get().coverFrom()).isEqualTo(40.0);
        assertThat(result.get().coverAfter()).isEqualTo(14.0);
    }

    @Test
    void soloTripIsTooExpensive() {
        var result = RebalanceMath.evaluate(DONOR, RECIPIENT, 0, T, PALLET_40, 10, MARGIN,
                q -> new BigDecimal("1796.51"));
        assertThat(result).isEmpty();
    }

    @Test
    void noSignalWhenCoversAreWithinThresholds() {
        assertThat(RebalanceMath.evaluate(DONOR, new Side(200, 20, 200), 0, T, PALLET_40, 10, MARGIN,
                q -> BigDecimal.ONE)).isEmpty();
        assertThat(RebalanceMath.evaluate(new Side(500, 30, 500), RECIPIENT, 0, T, PALLET_40, 10, MARGIN,
                q -> BigDecimal.ONE)).isEmpty();
    }

    @Test
    void inTransitReducesNeedAndQuantityRoundsDownToPack() {
        var result = RebalanceMath.evaluate(DONOR, RECIPIENT, 70, T, PALLET_40, 10, MARGIN, q -> BigDecimal.ONE);
        // need = 280 − 80 − 70 = 130 → 3 pallets of 40
        assertThat(result).get().extracting(RebalanceMath.Result::quantity).isEqualTo(120);
        assertThat(RebalanceMath.floorToPack(35, PALLET_40)).isEqualTo(30);
        assertThat(RebalanceMath.floorToPack(7, PALLET_40)).isZero();
    }

    @Test
    void transferPriceIsMaxOfMinimumAndMarkedUpDelta() {
        assertThat(TransferPricing.price(new BigDecimal("101.50"))).isEqualByComparingTo("150.00");
        assertThat(TransferPricing.estimate(240)).isEqualByComparingTo("218.90");
        assertThat(TransferPricing.estimate(120)).isEqualByComparingTo("150.00");
        assertThat(TransferPricing.unitCostAfter(new BigDecimal("24.60"), new BigDecimal("150.00"), 120))
                .isEqualByComparingTo("25.85");
    }
}
