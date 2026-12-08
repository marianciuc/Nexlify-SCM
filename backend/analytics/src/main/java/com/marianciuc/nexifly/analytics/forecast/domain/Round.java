package com.marianciuc.nexifly.analytics.forecast.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Output rounding, HALF_UP through {@link BigDecimal#valueOf(double)}: quantities 2 decimals, ratios 4. */
public final class Round {

    private Round() {
    }

    /** Quantity: 2 decimals. */
    public static double q2(double x) {
        return BigDecimal.valueOf(x).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    /** Ratio (WAPE, bias, MASE, fractions): 4 decimals. */
    public static double r4(double x) {
        return BigDecimal.valueOf(x).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }
}
