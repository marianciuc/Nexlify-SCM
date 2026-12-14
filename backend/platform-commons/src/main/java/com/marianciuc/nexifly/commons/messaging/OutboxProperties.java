package com.marianciuc.nexifly.commons.messaging;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code nexlify.outbox.*}. The relay schedule itself is configured by {@code nexlify.outbox.relay.fixed-delay-ms}
 * (default 500) and {@code nexlify.outbox.relay.initial-delay-ms} (default 5000).
 */
@ConfigurationProperties("nexlify.outbox")
public record OutboxProperties(
        @DefaultValue("100") int batchSize,
        @DefaultValue("10") int maxAttempts,
        @DefaultValue("5s") Duration sendTimeout) {
}
