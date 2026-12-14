package com.marianciuc.nexifly.billing.payment.gateway;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.stripe.StripeClient;
import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.StripeException;
import com.stripe.model.Account;
import com.stripe.model.Refund;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.AccountCreateParams;
import com.stripe.param.AccountLinkCreateParams;
import com.stripe.param.RefundCreateParams;
import com.stripe.param.TransferCreateParams;
import com.stripe.param.TransferReversalCreateParams;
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
                        .putMetadata("paymentId", paymentId)
                        // WS-8 separate charges and transfers: the seller transfers of this order share one group
                        .setTransferGroup(transferGroup(request.orderId()))
                        .build())
                .setExpiresAt(request.expiresAt().getEpochSecond());
        if (request.payerEmail() != null && !request.payerEmail().isBlank()) {
            params.setCustomerEmail(request.payerEmail());
        }
        switch (request.method()) {
            case "p24" -> params.addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.P24);
            case "blik" -> params.addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.BLIK);
            default -> params.addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.CARD);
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

    /** {@code transfer_group} of an order: every PaymentIntent and Transfer of it carries the same one. */
    public static String transferGroup(UUID orderId) {
        return "order-" + orderId;
    }

    // ------------------------------------------------------------------------- WS-8 Stripe Connect

    @Override
    public ConnectedAccount createConnectedAccount(UUID companyId, String email, String idempotencyKey) {
        AccountCreateParams.Builder params = AccountCreateParams.builder()
                .setType(AccountCreateParams.Type.EXPRESS)
                .setCountry("PL")
                .setCapabilities(AccountCreateParams.Capabilities.builder()
                        .setCardPayments(AccountCreateParams.Capabilities.CardPayments.builder().setRequested(true).build())
                        .setTransfers(AccountCreateParams.Capabilities.Transfers.builder().setRequested(true).build())
                        .build())
                .putMetadata("companyId", companyId.toString());
        if (email != null && !email.isBlank()) {
            params.setEmail(email);
        }
        try {
            return toAccount(client.v1().accounts().create(params.build(),
                    RequestOptions.builder().setIdempotencyKey(idempotencyKey).build()));
        } catch (StripeException e) {
            log.error("Stripe Account.create failed for company {}: {}", companyId, e.getMessage());
            throw BillingErrors.gateway("Stripe: " + e.getMessage());
        }
    }

    @Override
    public String createAccountLink(String accountId, String refreshUrl, String returnUrl) {
        try {
            return client.v1().accountLinks().create(AccountLinkCreateParams.builder()
                    .setAccount(accountId)
                    .setType(AccountLinkCreateParams.Type.ACCOUNT_ONBOARDING)
                    .setRefreshUrl(refreshUrl)
                    .setReturnUrl(returnUrl)
                    .build()).getUrl();
        } catch (StripeException e) {
            log.error("Stripe AccountLink.create failed for {}: {}", accountId, e.getMessage());
            throw BillingErrors.gateway("Stripe: " + e.getMessage());
        }
    }

    @Override
    public ConnectedAccount retrieveAccount(String accountId) {
        try {
            return toAccount(client.v1().accounts().retrieve(accountId));
        } catch (StripeException e) {
            log.error("Stripe Account.retrieve failed for {}: {}", accountId, e.getMessage());
            throw BillingErrors.gateway("Stripe: " + e.getMessage());
        }
    }

    static ConnectedAccount toAccount(Account a) {
        List<String> due = a.getRequirements() == null || a.getRequirements().getCurrentlyDue() == null
                ? List.of() : a.getRequirements().getCurrentlyDue();
        boolean transfers = a.getCapabilities() != null && "active".equals(a.getCapabilities().getTransfers());
        return new ConnectedAccount(a.getId(), Boolean.TRUE.equals(a.getDetailsSubmitted()),
                Boolean.TRUE.equals(a.getChargesEnabled()), Boolean.TRUE.equals(a.getPayoutsEnabled()), transfers, due,
                a.getRequirements() == null ? null : a.getRequirements().getDisabledReason());
    }

    @Override
    public TransferResult createTransfer(TransferRequest request) {
        try {
            TransferCreateParams.Builder params = TransferCreateParams.builder()
                    .setAmount(Amounts.toMinor(request.amount()))
                    .setCurrency("pln")
                    .setDestination(request.destinationAccount())
                    .setTransferGroup(request.transferGroup())
                    .putMetadata("transferId", request.transferId().toString());
            if (request.description() != null) {
                params.setDescription(request.description());
            }
            if (request.sourcePaymentIntent() != null) {
                // tied to the buyer's charge: the transfer works before the charge's funds are available
                String charge = client.v1().paymentIntents().retrieve(request.sourcePaymentIntent()).getLatestCharge();
                if (charge != null) {
                    params.setSourceTransaction(charge);
                }
            }
            return new TransferResult(client.v1().transfers().create(params.build(),
                    RequestOptions.builder().setIdempotencyKey("transfer-" + request.transferId()).build()).getId());
        } catch (StripeException e) {
            log.warn("Stripe Transfer.create failed for {}: {}", request.transferId(), e.getMessage());
            throw new TransferFailedException(e.getCode() == null ? "TRANSFER_FAILED" : e.getCode().toUpperCase(),
                    e instanceof InvalidRequestException, "Stripe: " + e.getMessage());
        }
    }

    @Override
    public String reverseTransfer(String providerTransferId, BigDecimal amount, String idempotencyKey) {
        try {
            return client.v1().transfers().reversals().create(providerTransferId,
                    TransferReversalCreateParams.builder().setAmount(Amounts.toMinor(amount)).build(),
                    RequestOptions.builder().setIdempotencyKey("reversal-" + idempotencyKey).build()).getId();
        } catch (StripeException e) {
            log.warn("Stripe TransferReversal.create failed for {}: {}", providerTransferId, e.getMessage());
            throw new TransferFailedException(e.getCode() == null ? "REVERSAL_FAILED" : e.getCode().toUpperCase(),
                    e instanceof InvalidRequestException, "Stripe: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------------- WS-8 plan subscriptions

    @Override
    public CheckoutSession createRepaymentCheckout(RepaymentRequest request) {
        String id = request.agreementId().toString();
        SessionCreateParams.Builder params = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .setSuccessUrl(request.successUrl())
                .setCancelUrl(request.cancelUrl())
                .setClientReferenceId(request.orderNumber())
                .putMetadata("agreementId", id)
                .setPaymentIntentData(SessionCreateParams.PaymentIntentData.builder().putMetadata("agreementId", id).build())
                .addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.CARD)
                .addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.P24)
                .setExpiresAt(request.expiresAt().getEpochSecond())
                .addLineItem(SessionCreateParams.LineItem.builder().setQuantity(1L)
                        .setPriceData(SessionCreateParams.LineItem.PriceData.builder().setCurrency("pln")
                                .setUnitAmount(Amounts.toMinor(request.amount()))
                                .setProductData(SessionCreateParams.LineItem.PriceData.ProductData.builder()
                                        .setName("Spłata odroczonej płatności — " + request.orderNumber()).build()).build()).build());
        if (request.payerEmail() != null && !request.payerEmail().isBlank()) {
            params.setCustomerEmail(request.payerEmail());
        }
        try {
            Session s = client.v1().checkout().sessions().create(params.build(),
                    RequestOptions.builder().setIdempotencyKey("repay-" + id + "-" + UUID.randomUUID()).build());
            return new CheckoutSession(s.getId(), s.getUrl(), s.getPaymentIntent());
        } catch (StripeException e) {
            log.error("Stripe repayment Session.create failed for {}: {}", id, e.getMessage());
            throw BillingErrors.gateway("Stripe: " + e.getMessage());
        }
    }

    @Override
    public SubscriptionSession createSubscriptionCheckout(SubscriptionRequest request) {
        String id = request.checkoutId().toString();
        SessionCreateParams.Builder params = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.SUBSCRIPTION)
                .setSuccessUrl(request.returnUrl() + (request.returnUrl().contains("?") ? "&" : "?") + "checkout=" + id)
                .setCancelUrl(request.returnUrl() + (request.returnUrl().contains("?") ? "&" : "?") + "checkout=" + id)
                .setClientReferenceId(request.companyId().toString())
                // card only: BLIK / Przelewy24 do not support recurring charges
                .addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.CARD)
                .putMetadata("subscriptionCheckoutId", id)
                .putMetadata("companyId", request.companyId().toString())
                .setSubscriptionData(SessionCreateParams.SubscriptionData.builder()
                        .putMetadata("subscriptionCheckoutId", id)
                        .putMetadata("companyId", request.companyId().toString())
                        .build())
                .setExpiresAt(request.expiresAt().getEpochSecond())
                .addLineItem(SessionCreateParams.LineItem.builder()
                        .setQuantity(1L)
                        .setPriceData(SessionCreateParams.LineItem.PriceData.builder()
                                .setCurrency("pln")
                                .setUnitAmount(Amounts.toMinor(request.amount()))
                                .setRecurring(SessionCreateParams.LineItem.PriceData.Recurring.builder()
                                        .setInterval(SessionCreateParams.LineItem.PriceData.Recurring.Interval.MONTH).build())
                                .setProductData(SessionCreateParams.LineItem.PriceData.ProductData.builder()
                                        .setName(request.planName()).build())
                                .build())
                        .build());
        if (request.payerEmail() != null && !request.payerEmail().isBlank()) {
            params.setCustomerEmail(request.payerEmail());
        }
        try {
            Session session = client.v1().checkout().sessions().create(params.build(),
                    RequestOptions.builder().setIdempotencyKey("subscription-" + id).build());
            return new SubscriptionSession(session.getId(), session.getUrl());
        } catch (StripeException e) {
            log.error("Stripe subscription Session.create failed for {}: {}", id, e.getMessage());
            throw BillingErrors.gateway("Stripe: " + e.getMessage());
        }
    }

    @Override
    public void cancelSubscription(String providerSubscriptionId) {
        try {
            client.v1().subscriptions().cancel(providerSubscriptionId);
        } catch (InvalidRequestException e) {
            log.info("Stripe subscription {} not cancellable: {}", providerSubscriptionId, e.getMessage());
        } catch (StripeException e) {
            throw BillingErrors.gateway("Stripe: " + e.getMessage());
        }
    }

    private static String withPayment(String url, String paymentId) {
        return url + (url.contains("?") ? "&" : "?") + "payment=" + paymentId;
    }
}
