package com.marianciuc.nexifly.analytics.forecast.domain;

/**
 * Croston (1972) with the Syntetos–Boylan correction (spec §5.5, §14.2): z = first non-zero demand, p = its 1-based week
 * index; then per later non-zero week z ← z + α(y − z), p ← p + α(q − p) with q = weeks since the previous non-zero
 * week; F = (1 − α/2)·z/p; no demand → 0.
 */
public final class CrostonSba {

    public static final double ALPHA = 0.1;

    /** Smoothed size, smoothed interval and the forecast per week. */
    public record Estimate(double z, double p, double forecast) {
    }

    private CrostonSba() {
    }

    public static double forecast(double[] y, double alpha) {
        return estimate(y, alpha).forecast();
    }

    public static Estimate estimate(double[] y, double alpha) {
        int last = -1;
        double z = 0;
        double p = 0;
        for (int t = 0; t < y.length; t++) {
            if (y[t] <= 0) {
                continue;
            }
            if (last < 0) {
                z = y[t];
                p = t + 1;
            } else {
                z += alpha * (y[t] - z);
                p += alpha * ((t - last) - p);
            }
            last = t;
        }
        return last < 0 ? new Estimate(0, 0, 0) : new Estimate(z, p, (1 - alpha / 2) * z / p);
    }
}
