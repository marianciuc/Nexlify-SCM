package com.marianciuc.nexifly.analytics.forecast.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Text of money and unit prices in the API: money 2 decimals, unit prices 4, never scientific notation. */
final class Fmt {

    private Fmt() {
    }

    static String money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    static String price(BigDecimal v) {
        return v == null ? null : v.setScale(4, RoundingMode.HALF_UP).toPlainString();
    }
}
