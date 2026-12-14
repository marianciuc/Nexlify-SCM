package com.marianciuc.nexifly.analytics.forecast.domain;

import java.math.BigDecimal;
import java.util.function.IntToDoubleFunction;

/**
 * Everything {@link Replenishment#compute} needs. {@code forecastOfWeek} maps h ≥ 1 to the forecast of the h-th
 * future week; {@code sigmaE} is the backtest RMSE (null → {@code salesSd}); stock figures are the live snapshot.
 */
public record ReplenishmentInput(String forecastState, IntToDoubleFunction forecastOfWeek, Double sigmaE,
        double salesSd, LeadTime lead, ServiceLevel level, int reviewWeeks, int overstockWeeks, int deadStockDays,
        int available, int onOrder, BigDecimal avgUnitCost, Integer daysSinceLastSale, boolean excluded) {
}
