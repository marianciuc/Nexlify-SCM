package com.marianciuc.nexifly.billing.payment.gateway;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Payment provider port. {@code stripe} = Stripe test mode via stripe-java; {@code fake} = offline stand-in for
 * the local profile (no network, the buyer completes the payment with {@code POST /api/v1/payments/{id}/simulate}).
 */
public interface PaymentGateway {

    /** {@code stripe} or {@code fake}; stored on the payment. */
    String name();

    /** A Checkout Session; {@code paymentId} is the idempotency key and the {@code metadata.paymentId}. */
    CheckoutSession createCheckout(CheckoutRequest request);

    /** Expires an open session (cancelled invoices, vault 11 §4.4a). Never throws for an already closed session. */
    void expireCheckout(String sessionId);

    /** Refunds part of a captured PaymentIntent; {@code idempotencyKey} = refund part id. */
    RefundResult refund(String paymentIntentId, BigDecimal amount, String idempotencyKey);

    boolean supportsSimulation();

    record CheckoutLine(String name, BigDecimal amount) {
    }

    record CheckoutRequest(UUID paymentId, UUID orderId, String orderNumber, String method, String payerEmail,
                           List<CheckoutLine> lines, java.time.Instant expiresAt) {
    }

    record CheckoutSession(String sessionId, String url, String paymentIntentId) {
    }

    /** {@code status}: succeeded | pending | failed. */
    record RefundResult(String refundId, String status) {
        public boolean succeeded() {
            return "succeeded".equals(status);
        }
    }
}
