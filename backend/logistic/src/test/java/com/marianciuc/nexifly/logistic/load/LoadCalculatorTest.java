package com.marianciuc.nexifly.logistic.load;

import java.util.ArrayList;
import java.util.List;

import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** T-OPT-01…04 (vault 21 §12). */
class LoadCalculatorTest {

    private final LoadCalculator calculator = new LoadCalculator();

    private static final List<PackagingLevel> FOIL = List.of(
            new PackagingLevel("UNIT", 1, null, 500, 100, 100, 1.06, false, 0, false, false),
            new PackagingLevel("CARTON", 6, null, 510, 310, 210, 6.36, false, 0, false, false),
            new PackagingLevel("PALLET", 240, "EUR", 1200, 800, 1400, 590, true, 2, false, false));

    @Nested
    class Units {

        @Test
        void fullPalletsPlusCartonsGiveMixedPallet() {
            // T-OPT-01: 300 rolls = 1 full pallet (240) + 60 rolls = 10 cartons (0.33 m³ > parcel limit) → 1 mixed pallet.
            LoadResult load = calculator.calculate(List.of(new LoadLine("foil", 300, FOIL)));

            assertThat(load.units()).hasSize(2);
            assertThat(load.units()).allMatch(u -> u.kind() == HuKind.EUR);
            assertThat(load.floorUnits()).isEqualTo(20);
            assertThat(load.weightKg()).isEqualTo(590 + 25 + 63.6);
            assertThat(load.units().get(1).stackable()).isFalse();
        }

        @Test
        void smallOrderIsAParcel() {
            // T-OPT-02: 12 rolls = 2 cartons, 0.066 m³, 12.7 kg → PARCELS.
            LoadResult load = calculator.calculate(List.of(new LoadLine("foil", 12, FOIL)));

            assertThat(load.units()).singleElement().satisfies(u -> {
                assertThat(u.kind()).isEqualTo(HuKind.PARCELS);
                assertThat(u.weightKg()).isEqualTo(12.7);
            });
            assertThat(load.floorUnits()).isEqualTo(1);
        }

        @Test
        void unknownProductUsesTheDefaultProfile() {
            LoadResult load = calculator.calculate(List.of(new LoadLine("x", 80, List.of())));

            assertThat(load.units()).hasSize(2).allMatch(u -> u.kind() == HuKind.EUR && u.weightKg() == 345.0);
        }

        @Test
        void mixedPalletsRespectHeightAndWeight() {
            List<PackagingLevel> heavy = List.of(new PackagingLevel("CARTON", 1, null, 600, 400, 400, 60, false, 0, false, false));
            LoadResult load = calculator.calculate(List.of(new LoadLine("heavy", 40, heavy)));

            // 4 boxes per layer × 60 kg = 240 kg per layer: 3 full layers (720 kg + tare) per pallet before 1000 kg.
            assertThat(load.units()).allSatisfy(u -> {
                assertThat(u.weightKg()).isLessThanOrEqualTo(1000);
                assertThat(u.heightMm()).isLessThanOrEqualTo(1800);
            });
            assertThat(load.weightKg()).isEqualTo(40 * 60 + 25.0 * load.units().size());
        }
    }

    @Nested
    class Vehicles {

        @Test
        void semiTakes33EuroPalletsNot34() {
            // T-OPT-04: floor check on 13.6 m × 2.48 m.
            assertThat(FloorPackingCheck.check(eur(33, false), 13600, 2480, 2700, 24000).ok()).isTrue();
            assertThat(FloorPackingCheck.check(eur(34, false), 13600, 2480, 2700, 24000).ok()).isFalse();
        }

        @Test
        void stackablePalletsUseHalfTheFloor() {
            assertThat(FloorPackingCheck.check(eur(40, true), 13600, 2480, 2700, 24000).ok()).isTrue();
        }

        @Test
        void smallestFeasibleTypeIsChosen() {
            LoadResult light = LoadResult.of(eur(2, false));
            LoadResult nine = LoadResult.of(eur(9, false));

            assertThat(VehicleTypeSelector.smallest(TestTypes.all(), light)).get().extracting("code").isEqualTo("VAN_3_5T");
            assertThat(VehicleTypeSelector.smallest(TestTypes.all(), nine)).get().extracting("code").isEqualTo("TRUCK_12T");
        }

        @Test
        void unitLongerThanTheBodyMovesToTheNextType() {
            // T-OPT-03: a 6 m long HU does not fit the van (4.85 m) nor the truck body length check passes at 7.2 m.
            LoadResult longHu = LoadResult.of(List.of(new HuSpec(HuKind.IND, 6000, 1000, 1000, 300, false, 1)));

            assertThat(VehicleTypeSelector.smallest(TestTypes.all(), longHu)).get().extracting("code").isEqualTo("TRUCK_12T");
        }

        @Test
        void tooHeavyForTheFleet() {
            LoadResult huge = LoadResult.of(eur(40, false));

            assertThat(VehicleTypeSelector.smallest(TestTypes.all(), huge)).isEmpty();
        }
    }

    static List<HuSpec> eur(int n, boolean stackable) {
        List<HuSpec> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(new HuSpec(HuKind.EUR, 1200, 800, 1200, 300, stackable, 2));
        }
        return list;
    }
}
