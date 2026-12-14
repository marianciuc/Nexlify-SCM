package com.marianciuc.nexifly.billing.payment.gateway;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** Offline gateway of the local profile: deterministic ids, simulated checkout page, refunds succeed at once. */
class FakePaymentGatewayTest {

    private static final UUID PAYMENT = UUID.fromString("11111111-2222-3333-4444-555555555555");

    @Test
    void checkoutPointsAtTheSimulatedPageWithFakeIds() {
        FakePaymentGateway gateway = new FakePaymentGateway("http://localhost:5173/buyer/payments/stripe");

        PaymentGateway.CheckoutSession s = gateway.createCheckout(request());

        assertThat(s.sessionId()).isEqualTo("cs_fake_11111111222233334444555555555555");
        assertThat(s.paymentIntentId()).isEqualTo("pi_fake_11111111222233334444555555555555");
        assertThat(s.url()).isEqualTo("http://localhost:5173/buyer/payments/stripe?payment=" + PAYMENT);
        assertThat(gateway.name()).isEqualTo("fake");
        assertThat(gateway.supportsSimulation()).isTrue();
    }

    @Test
    void checkoutUrlWithAQueryGetsAnAmpersand() {
        FakePaymentGateway gateway = new FakePaymentGateway("http://localhost/pay?lang=pl");
        assertThat(gateway.createCheckout(request()).url()).isEqualTo("http://localhost/pay?lang=pl&payment=" + PAYMENT);
    }

    @Test
    void refundSucceedsWithAnIdStableForTheIdempotencyKey() {
        FakePaymentGateway gateway = new FakePaymentGateway("http://localhost/pay");

        PaymentGateway.RefundResult first = gateway.refund("pi_fake_1", BigDecimal.TEN, "part-1");
        PaymentGateway.RefundResult again = gateway.refund("pi_fake_1", BigDecimal.TEN, "part-1");
        PaymentGateway.RefundResult other = gateway.refund("pi_fake_1", BigDecimal.TEN, "part-2");

        assertThat(first.succeeded()).isTrue();
        assertThat(first.refundId()).startsWith("re_fake_").isEqualTo(again.refundId()).isNotEqualTo(other.refundId());
        assertThatCode(() -> gateway.expireCheckout("cs_fake_x")).doesNotThrowAnyException();
    }

    private static PaymentGateway.CheckoutRequest request() {
        return new PaymentGateway.CheckoutRequest(PAYMENT, UUID.randomUUID(), "ZAM-1", "card", null,
                List.of(new PaymentGateway.CheckoutLine("Towary — FV/1", BigDecimal.TEN)), Instant.EPOCH);
    }
}
