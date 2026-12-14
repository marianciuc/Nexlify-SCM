package com.marianciuc.nexifly.logistic.load;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;

/**
 * Smallest feasible vehicle type for the quote and the solo cost (vault 21 §4.6): every jsprit dimension fits
 * (payload × 0.95, pallet places × 10, inner volume × 0.85) and the longest / highest HU fits the body.
 */
public final class VehicleTypeSelector {

    private VehicleTypeSelector() {
    }

    public static boolean fits(VehicleTypeEn type, LoadResult load) {
        return load.weightKg() <= type.getPayloadKg() * 0.95
                && load.floorUnits() <= type.getPallets() * 10
                && load.volumeDm3() <= capacityVolumeDm3(type)
                && load.maxHuLengthMm() <= type.getLengthMm()
                && load.maxHuHeightMm() <= type.getHeightMm();
    }

    public static int capacityVolumeDm3(VehicleTypeEn type) {
        return (int) Math.floor(type.getVolumeM3() * 0.85 * 1000);
    }

    public static Optional<VehicleTypeEn> smallest(List<VehicleTypeEn> types, LoadResult load) {
        return types.stream()
                .filter(t -> !t.isOptional())
                .sorted(Comparator.comparingInt(VehicleTypeEn::getSortOrder))
                .filter(t -> fits(t, load))
                .findFirst();
    }
}
