package com.marianciuc.nexifly.inventory.sourcing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.inventory.sourcing.SourcingPlanner.Allocation;
import com.marianciuc.nexifly.inventory.sourcing.SourcingPlanner.Demand;
import com.marianciuc.nexifly.inventory.sourcing.SourcingPlanner.Option;

/** T-SRC-01 (inventory part): subset enumeration, single warehouse first, minimal subsets, line split. */
class SourcingPlannerTest {

    static final UUID SZC1 = UUID.fromString("10000000-0000-0000-0000-000000000001");
    static final UUID POZ1 = UUID.fromString("10000000-0000-0000-0000-000000000003");
    static final UUID WAW1 = UUID.fromString("10000000-0000-0000-0000-000000000002");
    static final UUID GLUE = UUID.randomUUID();
    static final UUID GROUT = UUID.randomUUID();

    @Test
    @DisplayName("note 39 §2.1: glue on both, grout only in POZ1 → A = POZ1 alone first, B = SZC1+POZ1 is not minimal")
    void noteExampleSingleWarehouseFirst() {
        List<Option> options = SourcingPlanner.plan(
                List.of(new Demand(GLUE, 120), new Demand(GROUT, 40)),
                Map.of(GLUE, Map.of(SZC1, 500, POZ1, 200), GROUT, Map.of(POZ1, 60)),
                List.of(SZC1, POZ1));

        assertThat(options).hasSize(1);
        assertThat(options.getFirst().warehouses()).containsExactly(POZ1);
        assertThat(options.getFirst().singleWarehouse()).isTrue();
        assertThat(options.getFirst().allocation()).containsExactlyInAnyOrder(
                new Allocation(POZ1, GLUE, 120), new Allocation(POZ1, GROUT, 40));
    }

    @Test
    void splitWhenNoSingleWarehouseCovers() {
        List<Option> options = SourcingPlanner.plan(
                List.of(new Demand(GLUE, 120), new Demand(GROUT, 40)),
                Map.of(GLUE, Map.of(SZC1, 500, POZ1, 50), GROUT, Map.of(POZ1, 60)),
                List.of(SZC1, POZ1, WAW1));

        assertThat(options).hasSize(1);
        Option o = options.getFirst();
        assertThat(o.warehouses()).containsExactly(SZC1, POZ1);
        assertThat(o.allocation()).containsExactlyInAnyOrder(
                new Allocation(SZC1, GLUE, 120), new Allocation(POZ1, GROUT, 40));
    }

    @Test
    void severalSingleWarehousesInWarehouseOrderAndAtMostThree() {
        UUID fourth = UUID.randomUUID();
        List<Option> options = SourcingPlanner.plan(List.of(new Demand(GLUE, 80)),
                Map.of(GLUE, Map.of(SZC1, 100, POZ1, 100, WAW1, 100, fourth, 100)),
                List.of(POZ1, WAW1, SZC1, fourth));

        assertThat(options).hasSize(SourcingPlanner.MAX_OPTIONS);
        assertThat(options).extracting(o -> o.warehouses().getFirst()).containsExactly(POZ1, WAW1, SZC1);
        assertThat(options).allMatch(Option::singleWarehouse);
    }

    @Test
    void oneLineSplitAcrossWarehousesByLargestStock() {
        List<Option> options = SourcingPlanner.plan(List.of(new Demand(GLUE, 150)),
                Map.of(GLUE, Map.of(SZC1, 100, POZ1, 60, WAW1, 20)), List.of(POZ1, SZC1, WAW1));

        assertThat(options.getFirst().warehouses()).containsExactly(POZ1, SZC1);
        assertThat(options.getFirst().allocation()).containsExactly(
                new Allocation(SZC1, GLUE, 100), new Allocation(POZ1, GLUE, 50));
        // {SZC1, WAW1} = 120 < 150, {POZ1, WAW1} = 80: only {POZ1, SZC1} is minimal
        assertThat(options).hasSize(1);
    }

    @Test
    void noCoverageNoOptions() {
        assertThat(SourcingPlanner.plan(List.of(new Demand(GLUE, 1000)), Map.of(GLUE, Map.of(SZC1, 10)),
                List.of(SZC1))).isEmpty();
        assertThat(SourcingPlanner.plan(List.of(new Demand(GLUE, 1)), Map.of(), List.of())).isEmpty();
    }
}
