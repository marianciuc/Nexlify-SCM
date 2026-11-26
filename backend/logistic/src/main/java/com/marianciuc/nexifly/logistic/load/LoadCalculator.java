package com.marianciuc.nexifly.logistic.load;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
import org.springframework.stereotype.Component;

/**
 * Order lines → handling units (vault 21 §4.2, ADR-014): full pallets per product, loose cartons/units either as a
 * parcel shipment (≤ 0.30 m³, ≤ 150 kg, side ≤ 1200 mm) or as mixed EUR pallets built layer by layer
 * (height ≤ 1800 mm incl. 144 mm pallet, ≤ 1000 kg), with the volume lower bound check.
 */
@Component
public class LoadCalculator {

    static final int PALLET_LENGTH = 1200;
    static final int PALLET_WIDTH = 800;
    static final int PALLET_BASE_HEIGHT = 144;
    static final int MAX_PALLET_HEIGHT = 1800;
    static final double MAX_PALLET_WEIGHT = 1000;
    static final double PALLET_TARE_KG = 25;
    static final double PARCEL_MAX_VOLUME = 0.30;
    static final double PARCEL_MAX_WEIGHT = 150;

    /** Used when inventory has not published a profile for the product (assumption, documented in the report). */
    public static final List<PackagingLevel> DEFAULT_PROFILE = List.of(
            new PackagingLevel("UNIT", 1, null, 400, 300, 250, 8.0, true, 0, false, false),
            new PackagingLevel("PALLET", 40, "EUR", 1200, 800, 1400, 345.0, true, 2, false, false));

    public LoadResult calculate(List<LoadLine> lines) {
        List<HuSpec> units = new ArrayList<>();
        List<Box> loose = new ArrayList<>();
        for (LoadLine line : lines) {
            if (line.qty() <= 0) {
                continue;
            }
            List<PackagingLevel> profile = line.packaging() == null || line.packaging().isEmpty()
                    ? DEFAULT_PROFILE : line.packaging();
            int rest = line.qty();
            Optional<PackagingLevel> pallet = level(profile, "PALLET");
            if (pallet.isPresent() && pallet.get().unitsPerLevel() > 0) {
                PackagingLevel p = pallet.get();
                int full = rest / p.unitsPerLevel();
                rest = rest % p.unitsPerLevel();
                HuKind kind = "IND".equalsIgnoreCase(p.palletType()) ? HuKind.IND : HuKind.EUR;
                for (int i = 0; i < full; i++) {
                    units.add(new HuSpec(kind, p.lengthMm(), p.widthMm(), p.heightMm(), p.grossWeightKg(),
                            p.stackable(), Math.max(1, p.maxStackLayers())));
                }
            }
            if (rest == 0) {
                continue;
            }
            Optional<PackagingLevel> carton = level(profile, "CARTON");
            PackagingLevel box = carton.orElseGet(() -> level(profile, "UNIT").orElse(DEFAULT_PROFILE.get(0)));
            int count = carton.isPresent() && carton.get().unitsPerLevel() > 0
                    ? (int) Math.ceil(rest / (double) carton.get().unitsPerLevel()) : rest;
            for (int i = 0; i < count; i++) {
                loose.add(new Box(line.productKey(), box));
            }
        }
        if (!loose.isEmpty()) {
            units.addAll(packLoose(loose));
        }
        return LoadResult.of(units);
    }

    private static Optional<PackagingLevel> level(List<PackagingLevel> profile, String name) {
        return profile.stream().filter(l -> l.is(name)).findFirst();
    }

    private List<HuSpec> packLoose(List<Box> loose) {
        double volume = loose.stream().mapToDouble(b -> b.level.volumeM3()).sum();
        double weight = loose.stream().mapToDouble(b -> b.level.grossWeightKg()).sum();
        int maxSide = loose.stream().mapToInt(b -> Math.max(b.level.lengthMm(),
                Math.max(b.level.widthMm(), b.level.heightMm()))).max().orElse(0);
        if (volume <= PARCEL_MAX_VOLUME && weight <= PARCEL_MAX_WEIGHT && maxSide <= PALLET_LENGTH) {
            // Parcel mode: a 600 × 400 footprint with the height that holds the volume.
            int height = (int) Math.max(100, Math.ceil(volume / (0.6 * 0.4) * 1000));
            return List.of(new HuSpec(HuKind.PARCELS, 600, 400, height, round1(weight), false, 1));
        }
        // Heavy and large first, fragile on top; one box type per layer.
        Map<PackagingLevel, Integer> byType = new LinkedHashMap<>();
        loose.stream()
                .sorted(Comparator.<Box, Boolean>comparing(b -> b.level.fragile())
                        .thenComparing(b -> -(b.level.lengthMm() * b.level.widthMm()))
                        .thenComparing(b -> -b.level.grossWeightKg()))
                .forEach(b -> byType.merge(b.level, 1, Integer::sum));

        List<MixedPallet> pallets = new ArrayList<>();
        MixedPallet current = new MixedPallet();
        pallets.add(current);
        for (Map.Entry<PackagingLevel, Integer> entry : byType.entrySet()) {
            PackagingLevel t = entry.getKey();
            int remaining = entry.getValue();
            int perLayer = perLayer(t);
            int layerHeight = layerHeight(t);
            while (remaining > 0) {
                int inLayer = Math.min(remaining, perLayer);
                double layerWeight = inLayer * t.grossWeightKg();
                if (current.height + layerHeight > MAX_PALLET_HEIGHT || current.weight + layerWeight > MAX_PALLET_WEIGHT) {
                    if (current.layers == 0) {
                        // A single layer that does not fit the limits still goes on its own pallet.
                        current.add(layerHeight, layerWeight, inLayer * t.volumeM3());
                        remaining -= inLayer;
                        continue;
                    }
                    current = new MixedPallet();
                    pallets.add(current);
                    continue;
                }
                current.add(layerHeight, layerWeight, inLayer * t.volumeM3());
                remaining -= inLayer;
            }
        }
        // Volume lower bound: ⌈Σvol / (1.2 · 0.8 · 1.656 · 0.85)⌉ pallets at least.
        int lowerBound = (int) Math.ceil(volume / (1.2 * 0.8 * 1.656 * 0.85));
        while (pallets.size() < lowerBound) {
            pallets.add(rebalance(pallets));
        }
        List<HuSpec> result = new ArrayList<>();
        for (MixedPallet p : pallets) {
            if (p.layers == 0 && p.weight == PALLET_TARE_KG) {
                continue;
            }
            result.add(new HuSpec(HuKind.EUR, PALLET_LENGTH, PALLET_WIDTH, Math.min(MAX_PALLET_HEIGHT, p.height),
                    round1(p.weight), false, 1));
        }
        return result;
    }

    /** Splits the heaviest pallet in two (used only to honour the volume lower bound). */
    private static MixedPallet rebalance(List<MixedPallet> pallets) {
        MixedPallet heaviest = pallets.stream().max(Comparator.comparingDouble(p -> p.weight)).orElseThrow();
        MixedPallet split = new MixedPallet();
        double movedWeight = (heaviest.weight - PALLET_TARE_KG) / 2;
        int movedHeight = (heaviest.height - PALLET_BASE_HEIGHT) / 2;
        heaviest.weight -= movedWeight;
        heaviest.height -= movedHeight;
        split.add(movedHeight, movedWeight, 0);
        return split;
    }

    /** Boxes per layer on a 1200 × 800 pallet, two orientations in plan (at least one). */
    static int perLayer(PackagingLevel t) {
        int l = t.lengthMm();
        int w = t.widthMm();
        int a = (PALLET_LENGTH / Math.max(1, l)) * (PALLET_WIDTH / Math.max(1, w));
        int b = (PALLET_LENGTH / Math.max(1, w)) * (PALLET_WIDTH / Math.max(1, l));
        return Math.max(1, Math.max(a, b));
    }

    /** Boxes keep their upright orientation (conservative; `thisSideUp` boxes must anyway). */
    static int layerHeight(PackagingLevel t) {
        return t.heightMm();
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private record Box(String productKey, PackagingLevel level) {
    }

    private static final class MixedPallet {
        int height = PALLET_BASE_HEIGHT;
        double weight = PALLET_TARE_KG;
        double volume;
        int layers;

        void add(int layerHeight, double layerWeight, double layerVolume) {
            height += layerHeight;
            weight += layerWeight;
            volume += layerVolume;
            layers++;
        }
    }
}
