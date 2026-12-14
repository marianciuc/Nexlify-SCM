package com.marianciuc.nexifly.analytics.forecast.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** Purchase price arithmetic of spec §5.15: unit prices at scale 4 HALF_UP. */
public final class PriceStats {

    private PriceStats() {
    }

    /** Net amount / quantity; null when the quantity is not positive. */
    public static BigDecimal unitPrice(BigDecimal amountNet, int quantity) {
        if (amountNet == null || quantity <= 0) {
            return null;
        }
        return amountNet.divide(BigDecimal.valueOf(quantity), 4, RoundingMode.HALF_UP);
    }

    /** Σ amount / Σ quantity; null without quantity. */
    public static BigDecimal weightedAverage(List<BigDecimal> amounts, List<Integer> quantities) {
        if (amounts == null || quantities == null || amounts.size() != quantities.size()) {
            return null;
        }
        BigDecimal sum = BigDecimal.ZERO;
        long qty = 0;
        for (int i = 0; i < amounts.size(); i++) {
            if (amounts.get(i) == null || quantities.get(i) == null) {
                return null;
            }
            sum = sum.add(amounts.get(i));
            qty += quantities.get(i);
        }
        return qty > 0 ? sum.divide(BigDecimal.valueOf(qty), 4, RoundingMode.HALF_UP) : null;
    }

    /** (last − previous) / previous as a 4-decimal fraction; null when previous is null or 0 (decision 7). */
    public static Double changePct(BigDecimal last, BigDecimal previous) {
        if (last == null || previous == null || previous.signum() == 0) {
            return null;
        }
        return last.subtract(previous).divide(previous, 4, RoundingMode.HALF_UP).doubleValue();
    }
}
