package com.marianciuc.nexifly.users.subscription;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Paying for plans (WS-8).
 *
 * @param upgradeRequiresPayment a plan whose price is above the current plan's can only be bought through
 *                               {@code POST /companies/me/subscription/checkout}; {@code PUT} then answers 402
 *                               PLAN_PAYMENT_REQUIRED. Off by default so a stand without a payment provider keeps working.
 * @param billingUrl             billing service base URL (plan checkout)
 */
@ConfigurationProperties("nexlify.subscription-payment")
public record SubscriptionPaymentProperties(
        @DefaultValue("false") boolean upgradeRequiresPayment,
        @DefaultValue("http://localhost:8085") String billingUrl) {
}
