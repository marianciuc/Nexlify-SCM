package com.marianciuc.nexifly.commons.messaging;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code nexlify.outbox.*}. The relay schedule itself is configured by {@code nexlify.outbox.relay.fixed-delay-ms}
 * (default 500) and {@code nexlify.outbox.relay.initial-delay-ms} (default 5000).
 *
 * @param maxAttempts  attempts after which an event the broker can never accept (too large, not serializable) is parked
 *                     as FAILED; an unavailable broker or topic is retried without a limit and never counted
 * @param sendTimeout  upper bound of one send: also the relay producer's {@code max.block.ms}, {@code request.timeout.ms}
 *                     and {@code delivery.timeout.ms}
 * @param retryBackoff pause before a topic that could not be reached is tried again
 */
@ConfigurationProperties("nexlify.outbox")
public record OutboxProperties(
        @DefaultValue("100") int batchSize,
        @DefaultValue("10") int maxAttempts,
        @DefaultValue("5s") Duration sendTimeout,
        @DefaultValue("5s") Duration retryBackoff) {
}
