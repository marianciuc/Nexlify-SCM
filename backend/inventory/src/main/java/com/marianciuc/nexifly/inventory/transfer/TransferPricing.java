package com.marianciuc.nexifly.inventory.transfer;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Transfer price {@code max(P_min; ΔC × 1,1)} (vault 39 §4.3). Until logistics exposes
 * {@code POST /logistics/transfer-quotes}, ΔC (marginal cost of inserting the goods into an approved return leg) is
 * estimated linearly from the quantity exactly as the frontend estimate ({@code estimateTransferPrice}).
 */
public final class TransferPricing {

    public static final BigDecimal MIN_PRICE = new BigDecimal("150.00");
    public static final BigDecimal MARKUP = new BigDecimal("1.1");

    private TransferPricing() {
    }

    /** Estimated ΔC_insert for a quantity (PLN net, 2 dp). */
    public static BigDecimal estimateDeltaCost(int quantity) {
        return BigDecimal.valueOf(quantity).multiply(BigDecimal.valueOf(199))
                .divide(BigDecimal.valueOf(240), 2, RoundingMode.HALF_UP);
    }

    public static BigDecimal price(BigDecimal deltaCost) {
        BigDecimal byDelta = deltaCost.multiply(MARKUP).setScale(2, RoundingMode.HALF_UP);
        return byDelta.max(MIN_PRICE);
    }

    public static BigDecimal estimate(int quantity) {
        return price(estimateDeltaCost(quantity));
    }

    /** Unit cost after adding the transfer price spread over the quantity (shown as {@code unitCostAfter}). */
    public static BigDecimal unitCostAfter(BigDecimal unitCostBefore, BigDecimal price, int quantity) {
        return unitCostBefore.add(price.divide(BigDecimal.valueOf(quantity), 4, RoundingMode.HALF_UP));
    }
}
