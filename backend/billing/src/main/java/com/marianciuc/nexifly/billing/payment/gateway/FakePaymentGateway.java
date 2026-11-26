package com.marianciuc.nexifly.billing.payment.gateway;

import java.math.BigDecimal;
import java.util.UUID;

import lombok.extern.slf4j.Slf4j;

/**
 * FAKE gateway — local/offline only, NOT a payment provider. Sessions are {@code cs_fake_*}, intents
 * {@code pi_fake_*}, refunds succeed immediately. The checkout URL points at the frontend's simulated Stripe page
 * ({@code /buyer/payments/stripe?payment=<id>}); the outcome is applied by {@code POST /api/v1/payments/{id}/simulate}.
 */
@Slf4j
public class FakePaymentGateway implements PaymentGateway {

    private final String checkoutUrl;

    public FakePaymentGateway(String checkoutUrl) {
        this.checkoutUrl = checkoutUrl;
        log.warn("BILLING PAYMENT GATEWAY = FAKE (no Stripe key configured). Payments are simulated; never use outside local dev.");
    }

    @Override
    public String name() {
        return "fake";
    }

    @Override
    public CheckoutSession createCheckout(CheckoutRequest request) {
        String sep = checkoutUrl.contains("?") ? "&" : "?";
        return new CheckoutSession("cs_fake_" + request.paymentId().toString().replace("-", ""),
                checkoutUrl + sep + "payment=" + request.paymentId(),
                "pi_fake_" + request.paymentId().toString().replace("-", ""));
    }

    @Override
    public void expireCheckout(String sessionId) {
        // nothing to do offline
    }

    @Override
    public RefundResult refund(String paymentIntentId, BigDecimal amount, String idempotencyKey) {
        return new RefundResult("re_fake_" + UUID.nameUUIDFromBytes(idempotencyKey.getBytes()).toString().replace("-", ""),
                "succeeded");
    }

    @Override
    public boolean supportsSimulation() {
        return true;
    }
}
