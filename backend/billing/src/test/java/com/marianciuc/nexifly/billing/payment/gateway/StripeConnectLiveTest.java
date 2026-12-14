package com.marianciuc.nexifly.billing.payment.gateway;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.stripe.StripeClient;
import com.stripe.model.PaymentIntent;
import com.stripe.param.PaymentIntentCreateParams;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * LIVE against Stripe TEST mode (WS-8). Needs {@code STRIPE_SECRET_KEY=sk_test_...} in the environment of this process
 * only (skipped without it; never part of {@code test}/{@code check}): {@code ./gradlew liveTest}. The key is never
 * logged or asserted on. Every connected account created here is deleted afterwards.
 */
@Tag("live")
@EnabledIfEnvironmentVariable(named = "STRIPE_SECRET_KEY", matches = "sk_test_.+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class StripeConnectLiveTest {

    private static StripeClient client;
    private static StripePaymentGateway gateway;
    private static final List<String> accounts = new ArrayList<>();

    @BeforeAll
    static void setUp() {
        String key = System.getenv("STRIPE_SECRET_KEY");
        client = new StripeClient(key);
        BillingProperties.Payments props = new BillingProperties.Payments("stripe", false, key, "", java.time.Duration.ofSeconds(300),
                "https://example.com/return", "https://example.com/cancel", "https://example.com/fake",
                java.time.Duration.ofMinutes(30), "", "https://example.com/plan");
        gateway = new StripePaymentGateway(client, props);
    }

    @AfterAll
    static void deleteTestAccounts() {
        for (String id : accounts) {
            try {
                client.v1().accounts().delete(id);
                System.out.println("[live] deleted test account " + id);
            } catch (Exception e) {
                System.out.println("[live] could not delete " + id + ": " + e.getClass().getSimpleName());
            }
        }
    }

    private PaymentGateway.ConnectedAccount newAccount() {
        PaymentGateway.ConnectedAccount a = gateway.createConnectedAccount(UUID.randomUUID(), "live-test@example.com",
                "live-" + UUID.randomUUID());
        accounts.add(a.accountId());
        return a;
    }

    @Test
    @Order(1)
    void createsAnExpressAccountAndAnAccountLink() {
        PaymentGateway.ConnectedAccount a = newAccount();
        assertThat(a.accountId()).startsWith("acct_");
        assertThat(a.detailsSubmitted()).isFalse();
        assertThat(a.transfersEnabled()).isFalse();
        String url = gateway.createAccountLink(a.accountId(), "https://example.com/refresh", "https://example.com/return");
        assertThat(url).startsWith("https://connect.stripe.com/");
        PaymentGateway.ConnectedAccount again = gateway.retrieveAccount(a.accountId());
        assertThat(again.accountId()).isEqualTo(a.accountId());
        assertThat(again.requirementsDue()).isNotEmpty();
    }

    @Test
    @Order(2)
    void aPlnPaymentIntentWithTransferGroupIsConfirmedWithTestCard() throws Exception {
        UUID orderId = UUID.randomUUID();
        PaymentIntent pi = client.v1().paymentIntents().create(PaymentIntentCreateParams.builder()
                .setAmount(10_000L)
                .setCurrency("pln")
                .setTransferGroup(StripePaymentGateway.transferGroup(orderId))
                .setPaymentMethod("pm_card_visa")
                .setConfirm(true)
                .setAutomaticPaymentMethods(PaymentIntentCreateParams.AutomaticPaymentMethods.builder()
                        .setEnabled(true).setAllowRedirects(PaymentIntentCreateParams.AutomaticPaymentMethods.AllowRedirects.NEVER).build())
                .build());
        assertThat(pi.getStatus()).isEqualTo("succeeded");
        assertThat(pi.getCurrency()).isEqualTo("pln");
        assertThat(pi.getTransferGroup()).isEqualTo("order-" + orderId);
    }

    @Test
    @Order(3)
    void aTransferToANonOnboardedAccountIsRefusedCleanly() {
        PaymentGateway.ConnectedAccount a = newAccount();
        UUID transferId = UUID.randomUUID();
        assertThatThrownBy(() -> gateway.createTransfer(new PaymentGateway.TransferRequest(transferId, a.accountId(),
                new BigDecimal("10.00"), "order-" + UUID.randomUUID(), null, "live test")))
                .isInstanceOfSatisfying(PaymentGateway.TransferFailedException.class, e -> {
                    assertThat(e.code()).isNotBlank();
                    assertThat(e.getMessage()).doesNotContain("sk_test");
                    System.out.println("[live] transfer refused: code=" + e.code() + " permanent=" + e.permanent());
                });
    }

    @Test
    @Order(4)
    void webhookSignatureIsCheckedWithALocallyComputedSignature() throws Exception {
        String secret = "whsec_live_test_" + UUID.randomUUID();
        String payload = "{\"id\":\"evt_live\",\"type\":\"account.updated\"}";
        long ts = Instant.now().getEpochSecond();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = HexFormat.of().formatHex(mac.doFinal((ts + "." + payload).getBytes(StandardCharsets.UTF_8)));
        StripeWebhookVerifier verifier = new StripeWebhookVerifier(secret, 300, Clock.systemUTC());
        verifier.verify(payload, "t=" + ts + ",v1=" + sig);
        assertThatThrownBy(() -> verifier.verify(payload + " ", "t=" + ts + ",v1=" + sig)).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> verifier.verify(payload, null)).isInstanceOf(DomainException.class);
    }
}
