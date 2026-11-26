package com.marianciuc.nexifly.billing.payment.gateway;

import java.math.BigDecimal;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.stripe.StripeClient;
import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.StripeException;
import com.stripe.model.Refund;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.RefundCreateParams;
import com.stripe.param.checkout.SessionCreateParams;
import lombok.extern.slf4j.Slf4j;

/** Stripe test mode (vault 11 §4.2): Checkout Session in PLN with card / P24 / BLIK, idempotent by paymentId. */
@Slf4j
public class StripePaymentGateway implements PaymentGateway {

    private final StripeClient client;
    private final BillingProperties.Payments props;

    public StripePaymentGateway(BillingProperties.Payments props) {
        this(new StripeClient(props.stripeSecretKey()), props);
    }

    StripePaymentGateway(StripeClient client, BillingProperties.Payments props) {
        this.client = client;
        this.props = props;
    }

    @Override
    public String name() {
        return "stripe";
    }

    @Override
    public CheckoutSession createCheckout(CheckoutRequest request) {
        String paymentId = request.paymentId().toString();
        SessionCreateParams.Builder params = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .setSuccessUrl(withPayment(props.successUrl(), paymentId))
                .setCancelUrl(withPayment(props.cancelUrl(), paymentId))
                .setClientReferenceId(request.orderId().toString())
                .putMetadata("paymentId", paymentId)
                .putMetadata("orderNumber", request.orderNumber())
                .setPaymentIntentData(SessionCreateParams.PaymentIntentData.builder()
                        .putMetadata("paymentId", paymentId).build())
                .setExpiresAt(request.expiresAt().getEpochSecond());
        if (request.payerEmail() != null && !request.payerEmail().isBlank()) {
            params.setCustomerEmail(request.payerEmail());
        }
        if ("p24".equals(request.method())) {
            params.addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.P24)
                    .addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.BLIK);
        } else {
            params.addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.CARD);
        }
        for (CheckoutLine line : request.lines()) {
            params.addLineItem(SessionCreateParams.LineItem.builder()
                    .setQuantity(1L)
                    .setPriceData(SessionCreateParams.LineItem.PriceData.builder()
                            .setCurrency("pln")
                            .setUnitAmount(Amounts.toMinor(line.amount()))
                            .setProductData(SessionCreateParams.LineItem.PriceData.ProductData.builder()
                                    .setName(line.name()).build())
                            .build())
                    .build());
        }
        try {
            Session session = client.v1().checkout().sessions().create(params.build(),
                    RequestOptions.builder().setIdempotencyKey("checkout-" + paymentId).build());
            return new CheckoutSession(session.getId(), session.getUrl(), session.getPaymentIntent());
        } catch (StripeException e) {
            log.error("Stripe Session.create failed for payment {}: {}", paymentId, e.getMessage());
            throw BillingErrors.gateway("Stripe: " + e.getMessage());
        }
    }

    @Override
    public void expireCheckout(String sessionId) {
        try {
            client.v1().checkout().sessions().expire(sessionId);
        } catch (InvalidRequestException e) {
            log.info("Stripe session {} not expirable: {}", sessionId, e.getMessage());
        } catch (StripeException e) {
            throw BillingErrors.gateway("Stripe: " + e.getMessage());
        }
    }

    @Override
    public RefundResult refund(String paymentIntentId, BigDecimal amount, String idempotencyKey) {
        try {
            Refund refund = client.v1().refunds().create(RefundCreateParams.builder()
                            .setPaymentIntent(paymentIntentId)
                            .setAmount(Amounts.toMinor(amount))
                            .build(),
                    RequestOptions.builder().setIdempotencyKey("refund-" + idempotencyKey).build());
            return new RefundResult(refund.getId(), refund.getStatus());
        } catch (StripeException e) {
            log.error("Stripe Refund.create failed for {}: {}", paymentIntentId, e.getMessage());
            return new RefundResult(null, "failed");
        }
    }

    @Override
    public boolean supportsSimulation() {
        return false;
    }

    private static String withPayment(String url, String paymentId) {
        return url + (url.contains("?") ? "&" : "?") + "payment=" + paymentId;
    }
}
