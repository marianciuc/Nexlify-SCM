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

    @Test
    void connectTransfersRepaymentAndSubscriptionAreOfflineAndDeterministic() {
        FakePaymentGateway gateway = new FakePaymentGateway("http://localhost/pay");
        UUID company = UUID.randomUUID();
        PaymentGateway.ConnectedAccount a = gateway.createConnectedAccount(company, "a@b.pl", "k");
        assertThat(a.accountId()).startsWith("acct_fake_");
        assertThat(a.transfersEnabled()).isFalse();
        assertThat(gateway.createAccountLink(a.accountId(), "http://r", "http://ret")).isEqualTo("http://ret?fake=1");
        assertThat(gateway.createAccountLink(a.accountId(), "http://r", "http://ret?x=1")).isEqualTo("http://ret?x=1&fake=1");
        assertThat(gateway.retrieveAccount(a.accountId()).transfersEnabled()).isTrue();

        UUID transfer = UUID.randomUUID();
        assertThat(gateway.createTransfer(new PaymentGateway.TransferRequest(transfer, a.accountId(), new BigDecimal("1.00"), "g", null, null))
                .providerTransferId()).isEqualTo("tr_fake_" + transfer.toString().replace("-", ""));
        assertThat(gateway.reverseTransfer("tr_1", BigDecimal.ONE, "k")).isEqualTo(gateway.reverseTransfer("tr_1", BigDecimal.ONE, "k"))
                .startsWith("trr_fake_");

        UUID agreement = UUID.randomUUID();
        PaymentGateway.CheckoutSession repay = gateway.createRepaymentCheckout(new PaymentGateway.RepaymentRequest(agreement, "Z-1",
                BigDecimal.TEN, null, Instant.now(), "http://s", "http://c"));
        assertThat(repay.sessionId()).startsWith("cs_fake_repay_");
        assertThat(repay.url()).isNull();

        UUID checkout = UUID.randomUUID();
        PaymentGateway.SubscriptionSession sub = gateway.createSubscriptionCheckout(new PaymentGateway.SubscriptionRequest(checkout, company,
                "MAGAZYN", BigDecimal.TEN, null, Instant.now(), "http://localhost/plan"));
        assertThat(sub.url()).isEqualTo("http://localhost/plan?checkout=" + checkout);
        assertThat(gateway.createSubscriptionCheckout(new PaymentGateway.SubscriptionRequest(checkout, company, "MAGAZYN",
                BigDecimal.TEN, null, Instant.now(), "http://localhost/plan?x=1")).url()).isEqualTo("http://localhost/plan?x=1&checkout=" + checkout);
        assertThatCode(() -> gateway.cancelSubscription("sub_1")).doesNotThrowAnyException();
    }
}
