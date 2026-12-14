package com.marianciuc.nexifly.billing.config;

import java.time.Clock;

import com.marianciuc.nexifly.billing.payment.gateway.FakePaymentGateway;
import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.billing.payment.gateway.StripePaymentGateway;
import com.marianciuc.nexifly.billing.payment.gateway.StripeWebhookVerifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chooses the payment gateway. {@code billing.payments.gateway=auto}: Stripe when {@code STRIPE_SECRET_KEY} is set,
 * otherwise the clearly labelled fake — which is refused unless {@code billing.payments.allow-fake=true}
 * (profile {@code local} and tests), so a misconfigured prod never silently "accepts" payments.
 */
@Configuration
public class PaymentGatewayConfig {

    @Bean
    public PaymentGateway paymentGateway(BillingProperties props) {
        BillingProperties.Payments p = props.payments();
        boolean hasKey = p.stripeSecretKey() != null && p.stripeSecretKey().startsWith("sk_");
        String mode = p.gateway() == null ? "auto" : p.gateway().trim().toLowerCase();
        boolean useStripe = switch (mode) {
            case "stripe" -> true;
            case "fake" -> false;
            default -> hasKey;
        };
        if (useStripe) {
            if (!hasKey) {
                throw new IllegalStateException("billing.payments.gateway=stripe needs STRIPE_SECRET_KEY (sk_test_…)");
            }
            return new StripePaymentGateway(p);
        }
        if (!p.allowFake()) {
            throw new IllegalStateException("No STRIPE_SECRET_KEY configured and the fake payment gateway is not allowed "
                    + "(set billing.payments.allow-fake=true only for local development)");
        }
        return new FakePaymentGateway(p.fakeCheckoutUrl(), p.subscriptionReturnUrl());
    }

    @Bean
    public StripeWebhookVerifier stripeWebhookVerifier(BillingProperties props, Clock clock) {
        return new StripeWebhookVerifier(java.util.List.of(props.payments().webhookSecret(),
                props.payments().connectWebhookSecret()), props.payments().webhookTolerance().toSeconds(), clock);
    }
}
