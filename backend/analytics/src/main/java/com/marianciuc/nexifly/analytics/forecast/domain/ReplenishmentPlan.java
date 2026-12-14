package com.marianciuc.nexifly.analytics.forecast.domain;

import java.math.BigDecimal;

/**
 * Result of spec §5.9. {@code coverWeeks} null at d = 0 ("∞"); {@code excessQty}/{@code excessValue} only for
 * OVERSTOCK. Rounded: d, dlt, safetyStock, lead weeks, σ to 4 decimals, cover to 2.
 */
public record ReplenishmentPlan(ReplenishmentStatus status, double d, double dlt, double safetyStock,
        int reorderPoint, int orderUpTo, int position, int suggestedQty, Double coverWeeks, Integer excessQty,
        BigDecimal excessValue, double leadTimeWeeks, double sigmaLWeeks, double sigmaEUsed,
        String sigmaESource, double z) {

    public static final String BACKTEST = "BACKTEST";
    public static final String SALES_SD = "SALES_SD";
}
