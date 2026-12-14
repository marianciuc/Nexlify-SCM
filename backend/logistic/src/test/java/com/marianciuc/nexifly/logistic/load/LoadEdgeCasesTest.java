package com.marianciuc.nexifly.logistic.load;

import java.util.List;

import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Load building and vehicle checks beyond T-OPT-01…04: IND pallets, limits per dimension, floor orientations. */
class LoadEdgeCasesTest {

    private final LoadCalculator calculator = new LoadCalculator();

    @Test
    @DisplayName("IND pallet profile → IND units (13 floor units each); zero/negative quantities are ignored")
    void indPalletsAndEmptyLines() {
        List<PackagingLevel> ind = List.of(new PackagingLevel("PALLET", 10, "ind", 1200, 1000, 1500, 400, false, 0,
                false, false));

        LoadResult load = calculator.calculate(List.of(new LoadLine("a", 20, ind), new LoadLine("b", 0, ind),
                new LoadLine("c", -3, null)));

        assertThat(load.units()).hasSize(2).allSatisfy(u -> {
            assertThat(u.kind()).isEqualTo(HuKind.IND);
            assertThat(u.maxStack()).isEqualTo(1);                       // maxStackLayers 0 → 1
        });
        assertThat(load.floorUnits()).isEqualTo(26);
        assertThat(load.weightKg()).isEqualTo(800);
        assertThat(load.maxHuLengthMm()).isEqualTo(1200);
        assertThat(load.ldm()).isEqualTo(1.0);                           // 2 × 1.2 m² / 2.4
        assertThat(calculator.calculate(List.of()).units()).isEmpty();
    }

    @Test
    @DisplayName("a profile with only units (no carton, no pallet) packs loose units; a too-tall layer gets its own pallet")
    void unitsOnlyAndOversizedLayer() {
        List<PackagingLevel> tall = List.of(new PackagingLevel("UNIT", 1, null, 1200, 800, 1900, 80, false, 0, false,
                false));

        LoadResult load = calculator.calculate(List.of(new LoadLine("tower", 2, tall)));

        // one box per layer, 144 + 1900 mm > 1800 mm: each layer still goes on a pallet of its own (capped at
        // 1800 mm); 3.65 m³ needs ≥ 3 pallets by volume, so the heaviest pallet is split once more.
        assertThat(load.units()).hasSize(3).allSatisfy(u -> assertThat(u.kind()).isEqualTo(HuKind.EUR));
        assertThat(load.units()).extracting(HuSpec::heightMm).containsExactlyInAnyOrder(1094, 1800, 1094);
        assertThat(load.weightKg()).isEqualTo(2 * 80 + 3 * 25.0);
    }

    @Test
    @DisplayName("volume lower bound: light, bulky cartons are split over at least ⌈Σvol / usable pallet volume⌉ pallets")
    void volumeLowerBoundSplitsPallets() {
        // 600 × 400 × 100 mm, 1 kg: 4 per layer, 100 mm layers → 16 layers per pallet by height
        List<PackagingLevel> flat = List.of(new PackagingLevel("CARTON", 1, null, 600, 400, 100, 1, false, 0, false,
                false));
        LoadResult load = calculator.calculate(List.of(new LoadLine("flat", 64, flat)));

        double volume = 64 * 0.6 * 0.4 * 0.1;
        int lowerBound = (int) Math.ceil(volume / (1.2 * 0.8 * 1.656 * 0.85));
        // all 16 layers fit one pallet by height and weight, but 1.54 m³ needs 2 pallets: the load is split in two
        assertThat(lowerBound).isEqualTo(2);
        assertThat(load.units()).hasSize(2).allSatisfy(u -> {
            assertThat(u.heightMm()).isEqualTo(944);
            assertThat(u.weightKg()).isEqualTo(57);
        });
        assertThat(load.weightKg()).isEqualTo(64 + 25.0 * 2);
        assertThat(LoadCalculator.perLayer(flat.get(0))).isEqualTo(4);
        assertThat(LoadCalculator.layerHeight(flat.get(0))).isEqualTo(100);
    }

    @Test
    @DisplayName("perLayer takes the better orientation and at least one box")
    void perLayer() {
        PackagingLevel rotated = new PackagingLevel("CARTON", 1, null, 300, 400, 100, 1, false, 0, false, false);
        PackagingLevel huge = new PackagingLevel("CARTON", 1, null, 1500, 900, 100, 1, false, 0, false, false);
        PackagingLevel zero = new PackagingLevel("CARTON", 1, null, 0, 0, 100, 1, false, 0, false, false);

        assertThat(LoadCalculator.perLayer(rotated)).isEqualTo(8);       // 4 × 2 either way
        assertThat(LoadCalculator.perLayer(huge)).isEqualTo(1);
        assertThat(LoadCalculator.perLayer(zero)).isEqualTo(1200 * 800);
        assertThat(rotated.is("carton")).isTrue();
        assertThat(rotated.volumeM3()).isCloseTo(0.012, org.assertj.core.api.Assertions.within(1e-9));
    }

    @Test
    @DisplayName("VehicleTypeSelector: each jsprit dimension and the body size can rule a type out")
    void fitsPerDimension() {
        VehicleTypeEn van = TestTypes.van();     // 1100 kg, 8 pallets, 23.4 m³, 4850 × 2300 mm
        assertThat(VehicleTypeSelector.capacityVolumeDm3(van)).isBetween(19_889, 19_890);   // 23.4 m³ × 0.85
        assertThat(VehicleTypeSelector.fits(van, new LoadResult(List.of(), 1045, 1, 80, 3, 1200, 1500))).isTrue();
        assertThat(VehicleTypeSelector.fits(van, new LoadResult(List.of(), 1046, 1, 80, 3, 1200, 1500))).isFalse();
        assertThat(VehicleTypeSelector.fits(van, new LoadResult(List.of(), 100, 1, 81, 3, 1200, 1500))).isFalse();
        assertThat(VehicleTypeSelector.fits(van, new LoadResult(List.of(), 100, 19.9, 10, 3, 1200, 1500))).isFalse();
        assertThat(VehicleTypeSelector.fits(van, new LoadResult(List.of(), 100, 1, 10, 3, 4851, 1500))).isFalse();
        assertThat(VehicleTypeSelector.fits(van, new LoadResult(List.of(), 100, 1, 10, 3, 1200, 2301))).isFalse();
        VehicleTypeEn optional = TestTypes.type("VAN_RENTAL", "VAN", 5000, 20, 6000, 2400, 2500, 40, "1", "1", "1", 0);
        optional.setOptional(true);
        assertThat(VehicleTypeSelector.smallest(List.of(optional, van), new LoadResult(List.of(), 100, 1, 10, 3, 1200,
                1500))).contains(van);
    }

    @Test
    @DisplayName("floor check: long side across when it fits, too-wide units, payload and height limits, mixed kinds")
    void floorCheckBranches() {
        // IND 1200 × 1000 on a 2480 mm wide floor: 1000 + 1000 across, the third goes to a new row.
        HuSpec ind = new HuSpec(HuKind.IND, 1200, 1000, 1000, 300, false, 1);
        FloorPackingCheck.Result three = FloorPackingCheck.check(List.of(ind, ind, ind), 13600, 2480, 2700, 24000);
        assertThat(three.ok()).isTrue();
        assertThat(three.usedLengthMm()).isEqualTo(2400);
        assertThat(three.ldm()).isEqualTo(1.5);

        // 1200 mm deep row: a 1000 × 800 unit joins it with its short side across (1000 + 800 ≤ 2400)
        HuSpec small = new HuSpec(HuKind.EUR, 1000, 800, 1000, 100, false, 1);
        FloorPackingCheck.Result mixed = FloorPackingCheck.check(List.of(ind, small), 13600, 2400, 2700, 24000);
        assertThat(mixed.usedLengthMm()).isEqualTo(1200);

        // A unit wider than the body: placed long side across, its short side becomes the row depth.
        HuSpec wide = new HuSpec(HuKind.IND, 3000, 2600, 1000, 300, false, 1);
        FloorPackingCheck.Result tooWide = FloorPackingCheck.check(List.of(wide), 13600, 2480, 2700, 24000);
        assertThat(tooWide.usedLengthMm()).isEqualTo(2600);

        assertThat(FloorPackingCheck.check(List.of(ind), 13600, 2480, 2700, 200).ok()).isFalse();   // payload
        assertThat(FloorPackingCheck.check(List.of(ind), 13600, 2480, 900, 24000).ok()).isFalse();  // height

        // Stacking pairs only the same kind; different kinds or non-stackable tops stay on the floor.
        HuSpec eurStack = new HuSpec(HuKind.EUR, 1200, 800, 1000, 200, true, 2);
        HuSpec indStack = new HuSpec(HuKind.IND, 1200, 1000, 1000, 200, true, 2);
        HuSpec eurLoose = new HuSpec(HuKind.EUR, 1200, 800, 1000, 200, false, 2);
        FloorPackingCheck.Result stacked = FloorPackingCheck.check(List.of(eurStack, indStack, eurLoose), 13600, 2480,
                2700, 24000);
        assertThat(stacked.ok()).isTrue();
        assertThat(stacked.ldm()).isEqualTo(Math.round((0.96 + 1.2 + 0.96) / 2.4 * 100) / 100.0);
        FloorPackingCheck.Result pair = FloorPackingCheck.check(List.of(eurStack, eurStack), 13600, 2480, 2700, 24000);
        assertThat(pair.ldm()).isEqualTo(0.4);                             // one stack of two on the floor
        assertThat(FloorPackingCheck.check(List.of(eurStack, eurStack), 13600, 2480, 2000, 24000).ldm())
                .isEqualTo(0.8);                                           // too low for two layers
    }

    @Test
    @DisplayName("HU geometry: parcels use ⌈10 · vol / (0.96 · 1.6)⌉ floor units, footprint and volume in m")
    void huGeometry() {
        HuSpec parcel = new HuSpec(HuKind.PARCELS, 600, 400, 800, 20, false, 1);
        assertThat(parcel.volumeM3()).isCloseTo(0.192, org.assertj.core.api.Assertions.within(1e-9));
        assertThat(parcel.floorUnits()).isEqualTo(2);
        assertThat(parcel.footprintM2()).isCloseTo(0.24, org.assertj.core.api.Assertions.within(1e-9));
        assertThat(LoadResult.of(List.of(parcel)).floorUnits()).isEqualTo(2);
    }
}
