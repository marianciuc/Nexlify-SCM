package com.marianciuc.nexifly.integration.fx;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One published average rate (PLN per one unit of {@code currency}) of NBP table A.
 *
 * @param date    publication (effective) day of the rate
 * @param tableNo NBP table number, e.g. {@code 241/A/NBP/2026}
 */
public record FxRate(String currency, LocalDate date, BigDecimal mid, String tableNo) {
}
