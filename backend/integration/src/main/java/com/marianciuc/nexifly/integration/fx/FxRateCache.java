package com.marianciuc.nexifly.integration.fx;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Rates per (source mode, currency, day). A published rate never changes, so it is kept for good; a day without a
 * publication is kept as "none" only once that day is over (today's table may still appear).
 */
public interface FxRateCache {

    /** @return empty = unknown; an {@link Entry} with a null rate = known to have no publication that day */
    Optional<Entry> get(String mode, String currency, LocalDate date);

    void put(String mode, String currency, LocalDate date, FxRate rateOrNull);

    record Entry(FxRate rate) {
    }
}
