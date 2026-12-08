package com.marianciuc.nexifly.analytics.forecast.domain;

import java.util.Arrays;

/** Syntetos–Boylan–Croston (2005) classification over the last 52 weeks (spec §5.4, §14.2). */
public final class DemandClassifier {

    public static final double ADI_CUT = 1.32;
    public static final double CV2_CUT = 0.49;
    public static final int WEEKS = 52;

    private DemandClassifier() {
    }

    /**
     * ADI = weeks / non-zero weeks; CV² = (s/μ)² of the non-zero values with the sample s (one non-zero week → 0).
     *
     * @throws IllegalArgumentException when the window has no demand (the caller reports {@code NO_DEMAND} first)
     */
    public static Classification classify(double[] y) {
        double[] window = Arrays.copyOfRange(y, Math.max(0, y.length - WEEKS), y.length);
        double[] demand = Arrays.stream(window).filter(v -> v > 0).toArray();
        if (demand.length == 0) {
            throw new IllegalArgumentException("no demand in the last " + WEEKS + " weeks");
        }
        double adi = (double) window.length / demand.length;
        double cv2 = 0;
        if (demand.length > 1) {
            double mean = Arrays.stream(demand).average().orElseThrow();
            double ss = Arrays.stream(demand).map(v -> (v - mean) * (v - mean)).sum();
            cv2 = ss / (demand.length - 1) / (mean * mean);
        }
        return new Classification(of(adi, cv2), adi, cv2);
    }

    /** Both cut-offs are inclusive on the "≤" side. */
    public static DemandClass of(double adi, double cv2) {
        boolean frequent = adi <= ADI_CUT;
        boolean stable = cv2 <= CV2_CUT;
        if (frequent) {
            return stable ? DemandClass.SMOOTH : DemandClass.ERRATIC;
        }
        return stable ? DemandClass.INTERMITTENT : DemandClass.LUMPY;
    }
}
