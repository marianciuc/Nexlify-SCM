package com.marianciuc.nexifly.billing.common;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.ValidationException;
import tools.jackson.databind.JsonNode;

/** Money helpers: PLN, 2 dp, HALF_UP; wire format is a decimal string ({@code "48300.00"}). */
public final class Amounts {

    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    public static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private Amounts() {
    }

    public static BigDecimal scale(BigDecimal value) {
        return value == null ? ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    public static String str(BigDecimal value) {
        return scale(value).toPlainString();
    }

    public static String strOrNull(BigDecimal value) {
        return value == null ? null : str(value);
    }

    /** {@code value × pct / 100}, rounded to grosze. */
    public static BigDecimal percentOf(BigDecimal value, BigDecimal pct) {
        return scale(value.multiply(pct).divide(HUNDRED, 6, RoundingMode.HALF_UP));
    }

    public static boolean positive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }

    public static BigDecimal max0(BigDecimal value) {
        return value.signum() < 0 ? ZERO : scale(value);
    }

    /** Parses a client amount ("12.34"); 400 {@code VALIDATION_FAILED} when it is not a decimal. */
    public static BigDecimal parse(String raw, String field) {
        try {
            BigDecimal value = new BigDecimal(raw.trim());
            if (value.scale() > 2) {
                throw new ValidationException(ErrorCodes.VALIDATION_FAILED, field + " must have at most 2 decimals");
            }
            return scale(value);
        } catch (NumberFormatException | NullPointerException e) {
            throw new ValidationException(ErrorCodes.VALIDATION_FAILED, field + " must be a decimal string");
        }
    }

    /** Lenient money from an event payload: {@code {"amount":"1.00","currency":"PLN"}}, {@code "1.00"} or {@code 1.0}. */
    public static BigDecimal fromJson(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isObject()) {
            return fromJson(node.get("amount"));
        }
        if (node.isNumber()) {
            return scale(node.decimalValue());
        }
        String text = node.asString();
        return text == null || text.isBlank() ? null : scale(new BigDecimal(text.trim()));
    }

    /** grosze for Stripe's {@code unit_amount}. */
    public static long toMinor(BigDecimal value) {
        return scale(value).movePointRight(2).longValueExact();
    }

    public static BigDecimal fromMinor(long minor) {
        return scale(BigDecimal.valueOf(minor).movePointLeft(2));
    }
}
