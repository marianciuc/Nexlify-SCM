package com.marianciuc.nexifly.logistic.load;

import java.util.List;

/**
 * Shipment dimensions for the VRP (vault 21 §4.3).
 *
 * @param floorUnits pallet places × 10
 * @param ldm        loading metres = footprint / 2.4 m
 */
public record LoadResult(List<HuSpec> units, double weightKg, double volumeM3, int floorUnits, double ldm,
                         int maxHuLengthMm, int maxHuHeightMm) {

    public static LoadResult of(List<HuSpec> units) {
        double weight = 0;
        double volume = 0;
        int floor = 0;
        double footprint = 0;
        int maxLength = 0;
        int maxHeight = 0;
        for (HuSpec hu : units) {
            weight += hu.weightKg();
            volume += hu.volumeM3();
            floor += hu.floorUnits();
            footprint += hu.footprintM2();
            maxLength = Math.max(maxLength, Math.max(hu.lengthMm(), hu.widthMm()));
            maxHeight = Math.max(maxHeight, hu.heightMm());
        }
        return new LoadResult(List.copyOf(units), round1(weight), round3(volume), floor, round2(footprint / 2.4),
                maxLength, maxHeight);
    }

    public int volumeDm3() {
        return (int) Math.ceil(volumeM3 * 1000);
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000) / 1000.0;
    }
}
