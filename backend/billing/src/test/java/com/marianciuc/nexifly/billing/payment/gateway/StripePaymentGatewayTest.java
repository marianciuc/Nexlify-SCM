package com.marianciuc.nexifly.billing.payment.gateway;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.stripe.StripeClient;
import com.stripe.exception.ApiConnectionException;
import com.stripe.exception.InvalidRequestException;
import com.stripe.model.Refund;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.RefundCreateParams;
import com.stripe.param.checkout.SessionCreateParams;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Stripe Checkout / Refund calls built from our requests (vault 11 §4.2); stripe-java is mocked, no network. */
class StripePaymentGatewayTest {

    private static final UUID PAYMENT = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID ORDER = UUID.fromString("99999999-8888-7777-6666-555555555555");

    private final StripeClient client = mock(StripeClient.class, RETURNS_DEEP_STUBS);
    private final BillingProperties.Payments props = new BillingProperties.Payments("stripe", false, "sk_test_x", "whsec_x",
            Duration.ofSeconds(300), "https://app.nexlify.pl/buyer/payments/return", "https://app.nexlify.pl/return?tab=1",
            "http://localhost/fake", Duration.ofMinutes(30), "", "https://app.nexlify.pl/company/subscription");
    private final StripePaymentGateway gateway = new StripePaymentGateway(client, props);

    @Test
    void publicConstructorBuildsARealClientWithoutCallingStripe() {
        StripePaymentGateway real = new StripePaymentGateway(props);
        assertThat(real.name()).isEqualTo("stripe");
        assertThat(real.supportsSimulation()).isFalse();
    }

    @Test
    void cardCheckoutCarriesUrlsMetadataLinesInGroszeAndIdempotencyKey() throws Exception {
        Session session = mock(Session.class);
        when(session.getId()).thenReturn("cs_test_1");
        when(session.getUrl()).thenReturn("https://checkout.stripe.com/c/cs_test_1");
        when(session.getPaymentIntent()).thenReturn("pi_1");
        when(client.v1().checkout().sessions().create(any(SessionCreateParams.class), any(RequestOptions.class))).thenReturn(session);
        Instant expires = Instant.parse("2026-03-18T10:30:00Z");

        PaymentGateway.CheckoutSession out = gateway.createCheckout(new PaymentGateway.CheckoutRequest(PAYMENT, ORDER, "ZAM-7",
                "card", "buyer@pomorze.pl", List.of(new PaymentGateway.CheckoutLine("Transport — FV/T/1", new BigDecimal("123.45")),
                new PaymentGateway.CheckoutLine("Towary — FV/1", new BigDecimal("1230.00"))), expires));

        assertThat(out).isEqualTo(new PaymentGateway.CheckoutSession("cs_test_1", "https://checkout.stripe.com/c/cs_test_1", "pi_1"));
        ArgumentCaptor<SessionCreateParams> params = ArgumentCaptor.forClass(SessionCreateParams.class);
        ArgumentCaptor<RequestOptions> options = ArgumentCaptor.forClass(RequestOptions.class);
        verify(client.v1().checkout().sessions()).create(params.capture(), options.capture());
        SessionCreateParams p = params.getValue();
        assertThat(p.getSuccessUrl()).isEqualTo("https://app.nexlify.pl/buyer/payments/return?payment=" + PAYMENT);
        assertThat(p.getCancelUrl()).isEqualTo("https://app.nexlify.pl/return?tab=1&payment=" + PAYMENT);
        assertThat(p.getClientReferenceId()).isEqualTo(ORDER.toString());
        assertThat(p.getMetadata()).containsEntry("paymentId", PAYMENT.toString()).containsEntry("orderNumber", "ZAM-7");
        assertThat(p.getCustomerEmail()).isEqualTo("buyer@pomorze.pl");
        assertThat(p.getExpiresAt()).isEqualTo(expires.getEpochSecond());
        assertThat(p.getAllowedPaymentMethodTypes()).containsExactly(SessionCreateParams.AllowedPaymentMethodType.CARD);
        assertThat(p.getLineItems()).extracting(li -> li.getPriceData().getUnitAmount()).containsExactly(12345L, 123000L);
        assertThat(p.getLineItems()).extracting(li -> li.getPriceData().getCurrency()).containsOnly("pln");
        assertThat(options.getValue().getIdempotencyKey()).isEqualTo("checkout-" + PAYMENT);
    }

    @Test
    void p24CheckoutAllowsOnlyP24AndOmitsABlankEmail() throws Exception {
        Session session = mock(Session.class);
        when(client.v1().checkout().sessions().create(any(SessionCreateParams.class), any(RequestOptions.class))).thenReturn(session);

        gateway.createCheckout(new PaymentGateway.CheckoutRequest(PAYMENT, ORDER, "ZAM-7", "p24", " ",
                List.of(new PaymentGateway.CheckoutLine("Towary — FV/1", BigDecimal.TEN)), Instant.parse("2026-03-18T10:30:00Z")));

        ArgumentCaptor<SessionCreateParams> params = ArgumentCaptor.forClass(SessionCreateParams.class);
        verify(client.v1().checkout().sessions()).create(params.capture(), any(RequestOptions.class));
        assertThat(params.getValue().getAllowedPaymentMethodTypes()).containsExactly(SessionCreateParams.AllowedPaymentMethodType.P24);
        assertThat(params.getValue().getCustomerEmail()).isNull();
        // WS-8: the PaymentIntent of the checkout carries the order's transfer_group
        assertThat(params.getValue().getPaymentIntentData().getTransferGroup()).isEqualTo("order-" + ORDER);
    }

    @Test
    void blikCheckoutAllowsOnlyBlik() throws Exception {
        Session session = mock(Session.class);
        when(client.v1().checkout().sessions().create(any(SessionCreateParams.class), any(RequestOptions.class))).thenReturn(session);

        gateway.createCheckout(new PaymentGateway.CheckoutRequest(PAYMENT, ORDER, "ZAM-7", "blik", "a@b.pl",
                List.of(new PaymentGateway.CheckoutLine("Towary — FV/1", BigDecimal.TEN)), Instant.parse("2026-03-18T10:30:00Z")));

        ArgumentCaptor<SessionCreateParams> params = ArgumentCaptor.forClass(SessionCreateParams.class);
        verify(client.v1().checkout().sessions()).create(params.capture(), any(RequestOptions.class));
        assertThat(params.getValue().getAllowedPaymentMethodTypes()).containsExactly(SessionCreateParams.AllowedPaymentMethodType.BLIK);
    }

    @Test
    void stripeFailureOnCheckoutIsA502GatewayError() throws Exception {
        when(client.v1().checkout().sessions().create(any(SessionCreateParams.class), any(RequestOptions.class)))
                .thenThrow(new ApiConnectionException("connection reset"));

        assertThatThrownBy(() -> gateway.createCheckout(new PaymentGateway.CheckoutRequest(PAYMENT, ORDER, "ZAM-7", "card", null,
                List.of(), Instant.parse("2026-03-18T10:30:00Z"))))
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(BillingErrors.PAYMENT_GATEWAY_ERROR);
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getDetail()).contains("connection reset");
                });
    }

    @Test
    void expireIgnoresAnAlreadyClosedSessionButReportsOtherFailures() throws Exception {
        gateway.expireCheckout("cs_open");
        verify(client.v1().checkout().sessions()).expire("cs_open");

        when(client.v1().checkout().sessions().expire("cs_closed"))
                .thenThrow(new InvalidRequestException("Session is not open", null, null, null, 400, null));
        assertThatCode(() -> gateway.expireCheckout("cs_closed")).doesNotThrowAnyException();

        when(client.v1().checkout().sessions().expire("cs_down")).thenThrow(new ApiConnectionException("timeout"));
        assertThatThrownBy(() -> gateway.expireCheckout("cs_down"))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.getCode()).isEqualTo(BillingErrors.PAYMENT_GATEWAY_ERROR));
    }

    @Test
    void refundSendsGroszeWithIdempotencyKeyAndMapsTheResult() throws Exception {
        Refund refund = mock(Refund.class);
        when(refund.getId()).thenReturn("re_1");
        when(refund.getStatus()).thenReturn("succeeded");
        when(client.v1().refunds().create(any(RefundCreateParams.class), any(RequestOptions.class))).thenReturn(refund);

        PaymentGateway.RefundResult r = gateway.refund("pi_1", new BigDecimal("99.90"), "part-1");

        assertThat(r).isEqualTo(new PaymentGateway.RefundResult("re_1", "succeeded"));
        assertThat(r.succeeded()).isTrue();
        ArgumentCaptor<RefundCreateParams> params = ArgumentCaptor.forClass(RefundCreateParams.class);
        ArgumentCaptor<RequestOptions> options = ArgumentCaptor.forClass(RequestOptions.class);
        verify(client.v1().refunds()).create(params.capture(), options.capture());
        assertThat(params.getValue().getPaymentIntent()).isEqualTo("pi_1");
        assertThat(params.getValue().getAmount()).isEqualTo(9990L);
        assertThat(options.getValue().getIdempotencyKey()).isEqualTo("refund-part-1");
    }

    @Test
    void refundFailureIsReturnedAsFailedNotThrown() throws Exception {
        when(client.v1().refunds().create(any(RefundCreateParams.class), any(RequestOptions.class)))
                .thenThrow(new ApiConnectionException("down"));

        PaymentGateway.RefundResult r = gateway.refund("pi_1", BigDecimal.ONE, "part-2");

        assertThat(r).isEqualTo(new PaymentGateway.RefundResult(null, "failed"));
        assertThat(r.succeeded()).isFalse();
    }
}
