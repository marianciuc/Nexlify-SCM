package com.marianciuc.nexifly.billing.payment.gateway;

import java.time.Clock;
import java.util.List;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.net.Webhook;
import org.springframework.http.HttpStatus;

/**
 * {@code Stripe-Signature} check over the raw body (A08): HMAC-SHA256 with {@code whsec_…}, timestamp tolerance
 * 300 s. Any failure → 400 {@code BILLING_WEBHOOK_SIGNATURE_INVALID}. Runs before the body is parsed.
 */
public class StripeWebhookVerifier {

    private final List<String> secrets;
    private final long toleranceSeconds;
    private final Clock clock;

    /** {@code secret} may list several signing secrets separated by commas (account endpoint and Connect endpoint). */
    public StripeWebhookVerifier(String secret, long toleranceSeconds, Clock clock) {
        this(List.of((secret == null ? "" : secret).split(",")), toleranceSeconds, clock);
    }

    /** Several signing secrets: Stripe signs account events and Connect (connected-account) events with different ones. */
    public StripeWebhookVerifier(List<String> secrets, long toleranceSeconds, Clock clock) {
        this.secrets = secrets.stream().filter(s -> s != null && !s.isBlank()).map(String::trim).toList();
        this.toleranceSeconds = toleranceSeconds;
        this.clock = clock;
    }

    public void verify(String payload, String signatureHeader) {
        if (secrets.isEmpty()) {
            throw invalid("Webhook secret is not configured");
        }
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw invalid("Missing Stripe-Signature header");
        }
        SignatureVerificationException last = null;
        for (String secret : secrets) {
            try {
                Webhook.Signature.verifyHeader(payload, signatureHeader, secret, toleranceSeconds, clock);
                return;
            } catch (SignatureVerificationException e) {
                last = e;
            }
        }
        throw invalid(last == null ? "Signature verification failed" : last.getMessage());
    }

    private static DomainException invalid(String detail) {
        return new DomainException(BillingErrors.WEBHOOK_SIGNATURE_INVALID, HttpStatus.BAD_REQUEST, detail);
    }
}
