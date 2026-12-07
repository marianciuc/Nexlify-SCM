package com.marianciuc.nexifly.inventory.trade.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.marianciuc.nexifly.inventory.trade.price.PriceRules;

/** Line and order arithmetic of a sales order: HALF_EVEN on two decimals, VAT per line. */
public final class SalesOrderTotals {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** numeric(15,2) holds 13 integer digits. */
    private static final BigDecimal LIMIT = new BigDecimal("10000000000000");

    private SalesOrderTotals() {
    }

    /** {@code round2(netPrice x quantity x (1 - discountPct / 100))}. */
    public static BigDecimal lineNet(BigDecimal netPrice, int quantity, BigDecimal discountPct) {
        BigDecimal factor = BigDecimal.ONE.subtract(discountPct.divide(HUNDRED));
        return netPrice.multiply(BigDecimal.valueOf(quantity)).multiply(factor).setScale(2, RoundingMode.HALF_EVEN);
    }

    /** {@code round2(lineNet x rate / 100)}; {@code 0}, {@code ZW} and any non-numeric rate carry no VAT. */
    public static BigDecimal lineVat(BigDecimal lineNet, String vatRate) {
        BigDecimal rate;
        try {
            rate = new BigDecimal(vatRate);
        } catch (NumberFormatException | NullPointerException e) {
            return BigDecimal.ZERO.setScale(2);
        }
        return lineNet.multiply(rate).divide(HUNDRED).setScale(2, RoundingMode.HALF_EVEN);
    }

    /** A sum that would not fit numeric(15,2) is a validation error, never a database error. */
    public static BigDecimal fits(BigDecimal amount) {
        if (amount.abs().compareTo(LIMIT) >= 0) {
            throw PriceRules.tier("netPrice", "The order amount is too large");
        }
        return amount;
    }
}
