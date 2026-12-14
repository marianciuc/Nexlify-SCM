package com.marianciuc.nexifly.billing.payment.gateway;

import java.math.BigDecimal;
import java.util.List;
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

    @Override
    public ConnectedAccount createConnectedAccount(UUID companyId, String email, String idempotencyKey) {
        return new ConnectedAccount("acct_fake_" + companyId.toString().replace("-", "").substring(0, 16),
                false, false, false, false, List.of("external_account", "individual.verification.document"), null);
    }

    @Override
    public String createAccountLink(String accountId, String refreshUrl, String returnUrl) {
        return returnUrl + (returnUrl.contains("?") ? "&" : "?") + "fake=1";
    }

    /** Stateless: the simulated onboarding result lives in billing's own table, so a refresh keeps what is stored. */
    @Override
    public ConnectedAccount retrieveAccount(String accountId) {
        return new ConnectedAccount(accountId, true, true, true, true, List.of(), null);
    }

    @Override
    public TransferResult createTransfer(TransferRequest request) {
        return new TransferResult("tr_fake_" + request.transferId().toString().replace("-", ""));
    }

    @Override
    public String reverseTransfer(String providerTransferId, BigDecimal amount, String idempotencyKey) {
        return "trr_fake_" + UUID.nameUUIDFromBytes(idempotencyKey.getBytes()).toString().replace("-", "");
    }

    @Override
    public CheckoutSession createRepaymentCheckout(RepaymentRequest request) {
        String id = request.agreementId().toString().replace("-", "");
        return new CheckoutSession("cs_fake_repay_" + id, null, "pi_fake_repay_" + id);
    }

    @Override
    public SubscriptionSession createSubscriptionCheckout(SubscriptionRequest request) {
        String sep = request.returnUrl().contains("?") ? "&" : "?";
        return new SubscriptionSession("cs_fake_sub_" + request.checkoutId().toString().replace("-", ""),
                request.returnUrl() + sep + "checkout=" + request.checkoutId());
    }

    @Override
    public void cancelSubscription(String providerSubscriptionId) {
        // nothing to do offline
    }
}
