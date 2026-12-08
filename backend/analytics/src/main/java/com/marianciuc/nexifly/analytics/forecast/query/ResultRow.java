package com.marianciuc.nexifly.analytics.forecast.query;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One {@code forecast_results} row without {@code run_id}: one field per column, in column order. {@code forecast},
 * {@code backtest}, {@code candidates} and {@code seasonalIndices} are JSON texts (spec §6.1 layouts); {@code calc} is the JSON of the calculation numbers
 * (V6; null without a plan).
 */
public record ResultRow(UUID companyId, UUID productId, String status, String demandClass, String method,
                        Double alpha, int historyWeeks, Double velocity4w, Double velocity13w, Double velocity52w,
                        Instant lastSaleAt, Double forecastWeekly, String forecast, String backtest,
                        String candidates, String seasonalIndices, Double wape, Double bias, Double mase,
                        Double baselineWape, Double sigmaE, Double leadTimeDays, Double leadTimeSdDays,
                        String leadTimeSource, Integer leadTimeObs, UUID supplierId, String supplierName, Double dlt,
                        Double safetyStock, Integer reorderPoint, Integer orderUpTo, Integer available,
                        Integer onOrder, Integer suggestedQty, Double coverWeeks, Integer excessQty,
                        BigDecimal excessValue, Integer currentRopTotal, Integer purchased26w, Integer sold26w,
                        String purchaseVerdict, String calc) {
}
