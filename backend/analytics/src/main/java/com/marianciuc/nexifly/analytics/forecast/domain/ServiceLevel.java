package com.marianciuc.nexifly.analytics.forecast.domain;

import java.math.BigDecimal;
import java.util.Optional;

/** The four service levels with their z-values (spec §5.9); no other value exists. */
public enum ServiceLevel {
    P90(0.900, 1.2816), P95(0.950, 1.6449), P975(0.975, 1.9600), P99(0.990, 2.3263);

    private final double level;
    private final double z;

    ServiceLevel(double level, double z) {
        this.level = level;
        this.z = z;
    }

    public double level() {
        return level;
    }

    public double z() {
        return z;
    }

    public static Optional<ServiceLevel> of(BigDecimal level) {
        if (level == null) {
            return Optional.empty();
        }
        for (ServiceLevel s : values()) {
            if (BigDecimal.valueOf(s.level).compareTo(level) == 0) {
                return Optional.of(s);
            }
        }
        return Optional.empty();
    }
}
