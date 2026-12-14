package com.marianciuc.nexifly.billing.payment.gateway;

import java.math.BigDecimal;
import java.time.Instant;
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

    // ------------------------------------------------------------------------- WS-8 Stripe Connect

    /** Express connected account of a seller company; {@code idempotencyKey} makes a retried create return the same account. */
    ConnectedAccount createConnectedAccount(UUID companyId, String email, String idempotencyKey);

    /** One-time onboarding URL (Account Link, {@code account_onboarding}). */
    String createAccountLink(String accountId, String refreshUrl, String returnUrl);

    /** Current state at the provider (charges / payouts / transfers capability, open requirements). */
    ConnectedAccount retrieveAccount(String accountId);

    /** Transfer to a connected account (separate charges and transfers). Throws {@link TransferFailedException}. */
    TransferResult createTransfer(TransferRequest request);

    /** Reverses (part of) a transfer after a refund. Throws {@link TransferFailedException}. */
    String reverseTransfer(String providerTransferId, BigDecimal amount, String idempotencyKey);

    /** Checkout for the buyer's repayment of a financing agreement (metadata.agreementId); the agreement is repaid only by its verified event. */
    CheckoutSession createRepaymentCheckout(RepaymentRequest request);

    record RepaymentRequest(UUID agreementId, String orderNumber, BigDecimal amount, String payerEmail, Instant expiresAt,
                            String successUrl, String cancelUrl) {
    }

    // ------------------------------------------------------------------------- WS-8 plan subscriptions

    /** Checkout Session in subscription mode (monthly, card) for a WS-0 plan. */
    SubscriptionSession createSubscriptionCheckout(SubscriptionRequest request);

    /** Cancels a provider subscription; never throws for an already cancelled one. */
    void cancelSubscription(String providerSubscriptionId);

    record ConnectedAccount(String accountId, boolean detailsSubmitted, boolean chargesEnabled, boolean payoutsEnabled,
                            boolean transfersEnabled, List<String> requirementsDue, String disabledReason) {
    }

    /**
     * @param transferId          our {@code seller_transfers.id}: idempotency key {@code transfer-<id>} and metadata
     * @param sourcePaymentIntent the PaymentIntent the money came from ({@code source_transaction} = its charge), may be null
     */
    record TransferRequest(UUID transferId, String destinationAccount, BigDecimal amount, String transferGroup,
                           String sourcePaymentIntent, String description) {
    }

    record TransferResult(String providerTransferId) {
    }

    /** @param returnUrl page after the plan Checkout ({@code checkout=<id>} is appended) */
    record SubscriptionRequest(UUID checkoutId, UUID companyId, String planName, BigDecimal amount, String payerEmail,
                               Instant expiresAt, String returnUrl) {
    }

    record SubscriptionSession(String sessionId, String url) {
    }

    /** A transfer / reversal the provider refused. {@code permanent} = retrying the same request cannot succeed. */
    class TransferFailedException extends RuntimeException {

        private final boolean permanent;
        private final String code;

        public TransferFailedException(String code, boolean permanent, String message) {
            super(message);
            this.code = code;
            this.permanent = permanent;
        }

        public boolean permanent() {
            return permanent;
        }

        public String code() {
            return code;
        }
    }

    record CheckoutLine(String name, BigDecimal amount) {
    }

    record CheckoutRequest(UUID paymentId, UUID orderId, String orderNumber, String method, String payerEmail,
                           List<CheckoutLine> lines, Instant expiresAt) {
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
