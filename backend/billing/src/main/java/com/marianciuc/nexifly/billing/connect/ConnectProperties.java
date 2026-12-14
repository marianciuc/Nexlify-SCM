package com.marianciuc.nexifly.billing.connect;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code billing.connect.*}: where Stripe sends the seller after onboarding and how a failing transfer is retried.
 *
 * @param returnUrl   page after the Account Link flow (the frontend refreshes the account status there)
 * @param refreshUrl  page when the Account Link expired (the frontend asks for a new one)
 * @param maxAttempts transient transfer failures before a transfer is marked FAILED
 */
@ConfigurationProperties("billing.connect")
public record ConnectProperties(
        @DefaultValue("http://localhost:3000/supplier/payments") String returnUrl,
        @DefaultValue("http://localhost:3000/supplier/payments?refresh=1") String refreshUrl,
        @DefaultValue("5") int maxAttempts) {
}
