package com.marianciuc.nexifly.users.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * KYB through the integration ACL ({@code nexlify.users.kyb.*}, BL-54, note 37).
 *
 * @param integrationUrl     integration service (registry adapters); called with the system identity
 * @param redispatchAfter    a RUNNING case whose request was not answered by an event within this time is re-sent
 * @param reverificationGrace REVERIFICATION_DUE → BLOCKED after this period without a new submission (14 days)
 */
@ConfigurationProperties("nexlify.users.kyb")
public record KybProperties(
        @DefaultValue("http://localhost:8089") String integrationUrl,
        @DefaultValue("5m") Duration redispatchAfter,
        @DefaultValue("14d") Duration reverificationGrace) {
}
