package com.marianciuc.nexifly.integration.fx;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

/**
 * MOCK source (stand default): deterministic rates, published on business days only (weekends and Polish holidays
 * have none, like NBP). The mid is a fixed base per currency moved by up to +-0.4 % depending on the day, so a rate
 * of one day differs from another and tests can tell them apart.
 */
public class MockFxRateSource implements FxRateSource {

    static final Map<String, String> BASE = Map.ofEntries(
            Map.entry("EUR", "4.2500"), Map.entry("USD", "3.7000"), Map.entry("GBP", "4.9000"),
            Map.entry("CHF", "4.5500"), Map.entry("CZK", "0.1750"), Map.entry("SEK", "0.3900"),
            Map.entry("NOK", "0.3700"), Map.entry("DKK", "0.5700"), Map.entry("HUF", "0.0110"),
            Map.entry("JPY", "0.0250"), Map.entry("CAD", "2.7000"), Map.entry("AUD", "2.4000"),
            Map.entry("RON", "0.8500"), Map.entry("UAH", "0.0900"), Map.entry("TRY", "0.0900"),
            Map.entry("CNY", "0.5200"));

    @Override
    public Optional<FxRate> fetch(String currency, LocalDate date) {
        if (!PolishHolidays.isBusinessDay(date)) {
            return Optional.empty();
        }
        String base = BASE.getOrDefault(currency, "1.0000");
        long wobble = Math.floorMod(date.toEpochDay(), 9) - 4;                     // -4..4
        BigDecimal mid = new BigDecimal(base).multiply(BigDecimal.ONE.add(BigDecimal.valueOf(wobble, 3)))
                .setScale(4, RoundingMode.HALF_UP);
        return Optional.of(new FxRate(currency, date, mid, "MOCK/" + date + "/A"));
    }

    @Override
    public String mode() {
        return "MOCK";
    }
}
