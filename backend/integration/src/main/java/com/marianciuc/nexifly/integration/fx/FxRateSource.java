package com.marianciuc.nexifly.integration.fx;

import java.time.LocalDate;
import java.util.Optional;

/** Where rates come from: NBP (LIVE) or a deterministic stand source (MOCK). */
public interface FxRateSource {

    /** @return the rate NBP published exactly on {@code date}; empty when nothing was published (weekend, holiday) */
    Optional<FxRate> fetch(String currency, LocalDate date);

    /** MOCK or LIVE. */
    String mode();
}
