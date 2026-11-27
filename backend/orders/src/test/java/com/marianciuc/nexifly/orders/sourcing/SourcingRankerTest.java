package com.marianciuc.nexifly.orders.sourcing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog.Allocation;
import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog.Candidate;
import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog.Warehouse;
import com.marianciuc.nexifly.orders.sourcing.SourcingRanker.Evaluated;
import com.marianciuc.nexifly.orders.sourcing.SourcingRanker.Leg;
import com.marianciuc.nexifly.orders.sourcing.SourcingRanker.Ranking;

/** T-SRC-01, T-SRC-02, T-ORD-14 (ranking part): min Σ C_solo, ETA ≤ requiredBy, tie ±3 % → fewer warehouses. */
class SourcingRankerTest {

    static final LocalDate TUE = LocalDate.of(2026, 11, 24);
    static final LocalDate WED = TUE.plusDays(1);

    static Leg leg(String wh, String solo, LocalDate eta) {
        return new Leg(wh, wh, new BigDecimal(solo), new BigDecimal(solo).multiply(new BigDecimal("0.9625")), eta,
                "TRUCK_12T", false);
    }

    static Evaluated option(int rank, Leg... legs) {
        List<Warehouse> whs = java.util.Arrays.stream(legs).map(l -> new Warehouse(l.warehouseId(), l.warehouseId(), "")).toList();
        return new Evaluated(new Candidate(rank, whs, List.of(new Allocation(legs[0].warehouseId(), "glue", 120))),
                List.of(legs));
    }

    @Test
    @DisplayName("note 39 §2.1 example: A (POZ1 only, 1 222,75) beats B (SZC1 + POZ1, 1 042,50 + 675,50 = 1 718,00)")
    void noteExampleChoosesCheaperSingleWarehouse() {
        Evaluated a = option(2, leg("POZ1", "1222.75", WED));
        Evaluated b = option(1, leg("SZC1", "1042.50", TUE), leg("POZ1", "675.50", WED));

        Ranking r = SourcingRanker.rank(List.of(b, a), null);

        assertThat(r.chosen()).isSameAs(a);
        assertThat(b.soloCost()).isEqualByComparingTo("1718.00");
        assertThat(r.ordered()).containsExactly(a, b);
        assertThat(b.soloCost().subtract(a.soloCost())).isEqualByComparingTo("495.25");
    }

    @Test
    @DisplayName("T-SRC-02: an option whose ETA is after requiredBy is filtered out, even if cheaper")
    void lateOptionIsNotChosen() {
        Evaluated cheapLate = option(1, leg("POZ1", "1222.75", WED));
        Evaluated dearOnTime = option(2, leg("SZC1", "1042.50", TUE), leg("STG1", "675.50", TUE));

        Ranking r = SourcingRanker.rank(List.of(cheapLate, dearOnTime), TUE);

        assertThat(r.chosen()).isSameAs(dearOnTime);
        assertThat(r.onTime(cheapLate)).isFalse();
        assertThat(r.ordered()).containsExactly(dearOnTime, cheapLate);
    }

    @Test
    @DisplayName("T-SRC-02: no on-time option → DateUnreachable with the nearest date")
    void nothingOnTime() {
        Evaluated a = option(1, leg("POZ1", "1222.75", WED.plusDays(1)));
        Evaluated b = option(2, leg("SZC1", "900.00", WED));

        assertThatThrownBy(() -> SourcingRanker.rank(List.of(a, b), TUE))
                .isInstanceOfSatisfying(SourcingRanker.DateUnreachable.class,
                        e -> assertThat(e.nearest()).isEqualTo(WED));
    }

    @Test
    @DisplayName("tie within ±3 % → fewer warehouses wins; beyond 3 % the cheaper split wins")
    void tieBreakFewerWarehouses() {
        Evaluated single = option(2, leg("POZ1", "1000.00", TUE));
        Evaluated splitTie = option(1, leg("SZC1", "500.00", TUE), leg("POZ1", "475.00", TUE)); // 975 → 2.5 % cheaper
        assertThat(SourcingRanker.rank(List.of(splitTie, single), null).chosen()).isSameAs(single);

        Evaluated splitCheaper = option(1, leg("SZC1", "500.00", TUE), leg("POZ1", "460.00", TUE)); // 960 → 4 % cheaper
        assertThat(SourcingRanker.rank(List.of(splitCheaper, single), null).chosen()).isSameAs(splitCheaper);
    }

    @Test
    void equalCostAndSizeKeepsInventoryRank() {
        Evaluated first = option(1, leg("SZC1", "800.00", TUE));
        Evaluated second = option(2, leg("POZ1", "800.00", TUE));
        assertThat(SourcingRanker.rank(List.of(second, first), null).chosen()).isSameAs(first);
    }
}
