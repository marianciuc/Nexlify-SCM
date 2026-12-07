package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.commons.error.BadRequestException;

/**
 * Request amounts are checked as TEXT before {@code new BigDecimal}: plain digits, an optional fraction of at most two
 * digits, no exponent, no inner space, bounded by {@code NUMERIC(15,2)}. {@code 1e999999999} or {@code 0E-999999999}
 * would otherwise pass a scale check and blow up on the first {@code setScale}. Failures are 400 {@code VALIDATION_FAILED}
 * naming the field.
 */
public final class SettlementAmounts {

    private static final Pattern UNSIGNED = Pattern.compile("\\d{1,13}(\\.\\d{1,2})?");
    private static final Pattern SIGNED = Pattern.compile("-?\\d{1,13}(\\.\\d{1,2})?");
    private static final int REASON_MAX = 255;

    private SettlementAmounts() {
    }

    /** An amount above zero, scale 2. */
    public static BigDecimal positive(String raw, String field) {
        BigDecimal v = parse(raw, field, UNSIGNED);
        if (v.signum() <= 0) {
            throw new BadRequestException(field + " must be greater than zero");
        }
        return v;
    }

    /** An amount of zero or more, scale 2. */
    public static BigDecimal nonNegative(String raw, String field) {
        return parse(raw, field, UNSIGNED);
    }

    /** An amount of either sign, scale 2. */
    public static BigDecimal signed(String raw, String field) {
        return parse(raw, field, SIGNED);
    }

    /** A trimmed, non-blank reason of at most 255 characters. */
    public static String reason(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            throw new BadRequestException("reason is required");
        }
        if (s.length() > REASON_MAX) {
            throw new BadRequestException("reason must be at most " + REASON_MAX + " characters");
        }
        return s;
    }

    private static BigDecimal parse(String raw, String field, Pattern format) {
        String s = raw == null ? "" : raw.trim();
        if (!format.matcher(s).matches()) {
            throw new BadRequestException(field + " must be a decimal amount with at most 2 decimals");
        }
        return new BigDecimal(s).setScale(2);
    }
}
