package com.marianciuc.nexifly.integration.fx;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * NBP exchange rates (table A). {@code mode} MOCK (deterministic stand rates, the default) or LIVE (api.nbp.pl, key-less,
 * HTTPS only); {@code baseUrl} stays configurable (the only host the adapter ever calls); {@code maxLookbackDays} bounds
 * the walk back over weekends and holidays.
 */
@ConfigurationProperties("nexlify.integration.fx")
public record FxProperties(String mode, String baseUrl, Duration timeout, Integer maxLookbackDays) {

    public FxProperties {
        mode = mode == null || mode.isBlank() ? "MOCK" : mode.trim().toUpperCase(java.util.Locale.ROOT);
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://api.nbp.pl" : baseUrl.trim();
        timeout = timeout == null ? Duration.ofSeconds(10) : timeout;
        maxLookbackDays = maxLookbackDays == null || maxLookbackDays < 1 ? 10 : maxLookbackDays;
    }

    public boolean live() {
        return "LIVE".equals(mode);
    }
}
