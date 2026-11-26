package com.marianciuc.nexifly.billing.payment.gateway;

import java.time.Clock;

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

    private final String secret;
    private final long toleranceSeconds;
    private final Clock clock;

    public StripeWebhookVerifier(String secret, long toleranceSeconds, Clock clock) {
        this.secret = secret;
        this.toleranceSeconds = toleranceSeconds;
        this.clock = clock;
    }

    public void verify(String payload, String signatureHeader) {
        if (secret == null || secret.isBlank()) {
            throw invalid("Webhook secret is not configured");
        }
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw invalid("Missing Stripe-Signature header");
        }
        try {
            Webhook.Signature.verifyHeader(payload, signatureHeader, secret, toleranceSeconds, clock);
        } catch (SignatureVerificationException e) {
            throw invalid(e.getMessage());
        }
    }

    private static DomainException invalid(String detail) {
        return new DomainException(BillingErrors.WEBHOOK_SIGNATURE_INVALID, HttpStatus.BAD_REQUEST, detail);
    }
}
