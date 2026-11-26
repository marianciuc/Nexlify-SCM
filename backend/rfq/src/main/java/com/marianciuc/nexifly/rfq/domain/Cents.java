package com.marianciuc.nexifly.rfq.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Decimal-string money ↔ integer grosze, the same arithmetic as the frontend {@code toCents/fromCents}. */
public final class Cents {
    private Cents() {
    }

    public static long of(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        try {
            return new BigDecimal(value.trim().replace(',', '.')).movePointRight(2)
                    .setScale(0, RoundingMode.HALF_UP).longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            return 0;
        }
    }

    public static long of(BigDecimal value) {
        return value == null ? 0 : value.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValue();
    }

    public static String str(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }

    /** Normalised 2-dp decimal string, or null when the input is not a positive-or-zero number. */
    public static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            BigDecimal d = new BigDecimal(value.trim().replace(',', '.'));
            return d.signum() < 0 ? null : d.setScale(2, RoundingMode.HALF_UP).toPlainString();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** {@code cents × quantity}, rounded to whole grosze. */
    public static long times(long cents, BigDecimal quantity) {
        if (quantity == null) {
            return 0;
        }
        return BigDecimal.valueOf(cents).multiply(quantity).setScale(0, RoundingMode.HALF_UP).longValue();
    }

    public static long vat(long net, int ratePct) {
        return BigDecimal.valueOf(net).multiply(BigDecimal.valueOf(ratePct))
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValue();
    }
}
