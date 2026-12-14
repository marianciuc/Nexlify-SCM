package com.marianciuc.nexifly.logistic.load;

import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;

/** A handling unit produced by {@link LoadCalculator} (vault 21 §4.2). */
public record HuSpec(HuKind kind, int lengthMm, int widthMm, int heightMm, double weightKg, boolean stackable,
                     int maxStack) {

    public double volumeM3() {
        return lengthMm / 1000.0 * widthMm / 1000.0 * heightMm / 1000.0;
    }

    /** Floor places × 10 (jsprit dimension 1): EUR = 10, IND = 13, PARCELS = ⌈10 · vol / (0.96 · 1.6)⌉. */
    public int floorUnits() {
        return switch (kind) {
            case EUR -> 10;
            case IND -> 13;
            case PARCELS -> (int) Math.ceil(10 * volumeM3() / (0.96 * 1.6));
        };
    }

    public double footprintM2() {
        return lengthMm / 1000.0 * widthMm / 1000.0;
    }
}
