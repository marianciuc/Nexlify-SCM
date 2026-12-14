package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Decimals that come from a request of this package are checked as TEXT before {@code new BigDecimal}: plain digits,
 * an optional fraction, no sign, no exponent, bounded by the columns that store them. An exponent such as
 * {@code 1e999999999} or {@code 0E-999999999} would otherwise pass a scale check and blow up on the first
 * {@code setScale} or on the bind. Surrounding whitespace is trimmed.
 */
final class RequestDecimals {

    /** {@code invoice_lines.quantity NUMERIC(14,3)}. */
    static final Pattern QUANTITY = Pattern.compile("\\d{1,11}(\\.\\d{1,3})?");
    /** {@code invoice_lines.unit_price_net NUMERIC(15,4)}. */
    static final Pattern UNIT_PRICE = Pattern.compile("\\d{1,11}(\\.\\d{1,4})?");
    /** {@code invoices.gross_amount NUMERIC(15,2)}. */
    static final Pattern AMOUNT = Pattern.compile("\\d{1,13}(\\.\\d{1,2})?");
    /** The largest amount a {@code NUMERIC(15,2)} column holds. */
    static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999999.99");

    private RequestDecimals() {
    }

    /** The value of {@code raw} when it matches {@code format}; otherwise the exception {@code invalid} supplies. */
    static BigDecimal parse(String raw, Pattern format, Supplier<? extends RuntimeException> invalid) {
        String s = raw == null ? "" : raw.trim();
        if (!format.matcher(s).matches()) {
            throw invalid.get();
        }
        return new BigDecimal(s);
    }

    /** Whether an amount (of either sign) fits a {@code NUMERIC(15,2)} column. */
    static boolean fits(BigDecimal amount) {
        return amount.abs().compareTo(MAX_AMOUNT) <= 0;
    }
}
