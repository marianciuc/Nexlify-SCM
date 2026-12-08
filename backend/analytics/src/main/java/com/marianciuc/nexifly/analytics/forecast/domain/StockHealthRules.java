package com.marianciuc.nexifly.analytics.forecast.domain;

/** Spec §5.14: DEAD, then SLOW (cover by v13 above 26 weeks), NEW (first receipt under 30 days), ACTIVE. */
public final class StockHealthRules {

    public static final double SLOW_COVER_WEEKS = 26;
    public static final int NEW_DAYS = 30;

    private StockHealthRules() {
    }

    /**
     * {@code daysWithoutSale} null = never sold: the age of the stock (days since the first receipt) is used instead.
     */
    public static StockHealthStatus status(int available, Integer daysWithoutSale, int deadStockDays,
            Double coverWeeks13, Integer daysSinceFirstReceipt) {
        Integer idle = daysWithoutSale != null ? daysWithoutSale : daysSinceFirstReceipt;
        if (available > 0 && idle != null && idle >= deadStockDays) {
            return StockHealthStatus.DEAD;
        }
        if (coverWeeks13 != null && coverWeeks13 > SLOW_COVER_WEEKS) {
            return StockHealthStatus.SLOW;
        }
        if (daysSinceFirstReceipt != null && daysSinceFirstReceipt < NEW_DAYS) {
            return StockHealthStatus.NEW;
        }
        return StockHealthStatus.ACTIVE;
    }

    /** v4 / v13 − 1 as a 4-decimal fraction; null when v13 = 0. */
    public static Double trend(double v4, double v13) {
        return v13 == 0 ? null : Round.r4(v4 / v13 - 1);
    }
}
