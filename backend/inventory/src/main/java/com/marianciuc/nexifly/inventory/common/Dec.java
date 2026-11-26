package com.marianciuc.nexifly.inventory.common;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.marianciuc.nexifly.commons.error.ValidationException;

/** Decimal-string money helpers (frontend contract: net PLN as {@code "48300.00"}). */
public final class Dec {

    public static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private Dec() {
    }

    /** 2 dp, HALF_UP; null → null. */
    public static String money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    public static BigDecimal parse(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new ValidationException("INVENTORY_INVALID_AMOUNT", field + " is required");
        }
        try {
            return new BigDecimal(value.trim().replace(" ", "").replace(',', '.'));
        } catch (NumberFormatException e) {
            throw new ValidationException("INVENTORY_INVALID_AMOUNT", field + " is not a decimal: " + value);
        }
    }

    public static BigDecimal parseOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return new BigDecimal(value.trim().replace(" ", "").replace(',', '.'));
    }

    /** Percent points with one decimal, e.g. 22.4. */
    public static double pct1(BigDecimal value) {
        return value.setScale(1, RoundingMode.HALF_UP).doubleValue();
    }
}
