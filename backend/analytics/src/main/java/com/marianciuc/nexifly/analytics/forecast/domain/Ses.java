package com.marianciuc.nexifly.analytics.forecast.domain;

/** Simple exponential smoothing (spec §5.5): ℓ₁ = y₁, ℓₜ = ℓₜ₋₁ + α(yₜ − ℓₜ₋₁), forecast = last ℓ. */
public final class Ses {

    /** α grid, ascending: ties keep the smaller α. */
    public static final double[] ALPHAS = {0.1, 0.2, 0.3, 0.5};

    private Ses() {
    }

    public static double[] levels(double[] y, double alpha) {
        double[] l = new double[y.length];
        for (int t = 0; t < y.length; t++) {
            l[t] = t == 0 ? y[0] : l[t - 1] + alpha * (y[t] - l[t - 1]);
        }
        return l;
    }

    /** Σ (yₜ − ℓₜ₋₁)² over t = 2…n: one-step-ahead errors on the given data only. */
    public static double oneStepSse(double[] y, double alpha) {
        double level = y.length == 0 ? 0 : y[0];
        double sse = 0;
        for (int t = 1; t < y.length; t++) {
            double e = y[t] - level;
            sse += e * e;
            level += alpha * e;
        }
        return sse;
    }

    /** The α of {@link #ALPHAS} with the smallest one-step SSE; ties → the smaller α. */
    public static double bestAlpha(double[] y) {
        double best = ALPHAS[0];
        double bestSse = oneStepSse(y, best);
        for (int i = 1; i < ALPHAS.length; i++) {
            double sse = oneStepSse(y, ALPHAS[i]);
            if (sse < bestSse) {
                best = ALPHAS[i];
                bestSse = sse;
            }
        }
        return best;
    }

    /** Last level, 0 for an empty series. */
    static double lastLevel(double[] y, double alpha) {
        double[] l = levels(y, alpha);
        return l.length == 0 ? 0 : l[l.length - 1];
    }
}
