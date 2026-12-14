package com.marianciuc.nexifly.commons.messaging.dlt;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code nexlify.kafka.dlt.*}: retry policy before a failed record goes to {@code <topic>.DLT}.
 *
 * @param enabled         register the error handler (default {@code true})
 * @param initialInterval first back-off in ms (default 1000)
 * @param multiplier      back-off multiplier (default 2.0 → 1 s, 2 s, 4 s)
 * @param maxRetries      retries after the first attempt (default 3)
 * @param suffix          dead-letter topic suffix (default {@code .DLT})
 */
@ConfigurationProperties("nexlify.kafka.dlt")
public record DeadLetterProperties(Boolean enabled, Long initialInterval, Double multiplier, Integer maxRetries,
                                   String suffix) {

    public DeadLetterProperties {
        enabled = enabled == null || enabled;
        initialInterval = initialInterval == null ? 1_000L : initialInterval;
        multiplier = multiplier == null ? 2.0 : multiplier;
        maxRetries = maxRetries == null ? 3 : maxRetries;
        suffix = suffix == null ? ".DLT" : suffix;
    }
}
