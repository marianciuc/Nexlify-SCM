package com.marianciuc.nexifly.billing.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.LifoRelease.LiveAllocation;
import com.marianciuc.nexifly.billing.settlement.LifoRelease.Step;
import org.junit.jupiter.api.Test;

/** LIFO release of allocations when a correction lowers what is payable (spec §5.8.2, example §14.2). */
class LifoReleaseTest {

    private static final UUID P1 = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID P2 = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    private static final UUID P3 = UUID.fromString("00000000-0000-0000-0000-0000000000a3");

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertSteps(List<Step> steps, Object... idAndRemainder) {
        assertThat(steps).hasSize(idAndRemainder.length / 2);
        for (int i = 0; i < steps.size(); i++) {
            assertThat(steps.get(i).allocationId()).isEqualTo(idAndRemainder[2 * i]);
            assertThat(steps.get(i).remainder()).isEqualByComparingTo((String) idAndRemainder[2 * i + 1]);
        }
    }

    @Test
    void example14_2Split() {
        // P2 215.00 is newer than P1 400.00; payable fell from 615.00 to 369.00
        List<Step> steps = LifoRelease.plan(List.of(new LiveAllocation(P2, d("215.00")),
                new LiveAllocation(P1, d("400.00"))), d("246.00"));

        assertSteps(steps, P2, "0", P1, "369.00");
        assertThat(steps.get(1).remainder().scale()).isEqualTo(2);
    }

    @Test
    void excessEqualToNewestReleasesOnlyIt() {
        List<Step> steps = LifoRelease.plan(List.of(new LiveAllocation(P2, d("215.00")),
                new LiveAllocation(P1, d("400.00"))), d("215.00"));

        assertSteps(steps, P2, "0");
    }

    @Test
    void zeroExcessNothing() {
        List<LiveAllocation> live = List.of(new LiveAllocation(P1, d("400.00")));

        assertThat(LifoRelease.plan(live, d("0.00"))).isEmpty();
        assertThat(LifoRelease.plan(live, d("-5.00"))).isEmpty();
        assertThat(LifoRelease.plan(live, null)).isEmpty();
        assertThat(LifoRelease.plan(List.of(), d("10.00"))).isEmpty();
    }

    @Test
    void excessAboveAllReleasesAll() {
        List<Step> steps = LifoRelease.plan(List.of(new LiveAllocation(P3, d("10.00")),
                new LiveAllocation(P2, d("215.00")), new LiveAllocation(P1, d("400.00"))), d("1000.00"));

        assertSteps(steps, P3, "0", P2, "0", P1, "0");
    }

    @Test
    void oneCentShortOfAnAllocationKeepsOneCent() {
        List<Step> steps = LifoRelease.plan(List.of(new LiveAllocation(P2, d("215.00")),
                new LiveAllocation(P1, d("400.00"))), d("614.99"));

        assertSteps(steps, P2, "0", P1, "0.01");
    }
}
