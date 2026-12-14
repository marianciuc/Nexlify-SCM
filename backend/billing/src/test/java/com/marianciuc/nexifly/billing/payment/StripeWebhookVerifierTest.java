package com.marianciuc.nexifly.billing.payment;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.marianciuc.nexifly.billing.payment.gateway.StripeWebhookVerifier;
import com.marianciuc.nexifly.commons.error.DomainException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** T-BIL-05 / IT-STRIPE-03: Stripe-Signature HMAC over "t.payload", 300 s tolerance. */
class StripeWebhookVerifierTest {

    private static final String SECRET = "whsec_test_secret";
    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");
    private static final String PAYLOAD = "{\"id\":\"evt_1\",\"type\":\"checkout.session.completed\"}";

    private final StripeWebhookVerifier verifier = new StripeWebhookVerifier(SECRET, 300, Clock.fixed(NOW, ZoneOffset.UTC));

    static String header(String secret, long t, String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = HexFormat.of().formatHex(mac.doFinal((t + "." + payload).getBytes(StandardCharsets.UTF_8)));
        return "t=" + t + ",v1=" + sig;
    }

    @Test
    void validSignatureIsAccepted() throws Exception {
        assertThatCode(() -> verifier.verify(PAYLOAD, header(SECRET, NOW.getEpochSecond() - 10, PAYLOAD))).doesNotThrowAnyException();
    }

    @Test
    void wrongSecretOrTamperedBodyIsRejected() throws Exception {
        String other = header("whsec_other", NOW.getEpochSecond(), PAYLOAD);
        assertThatThrownBy(() -> verifier.verify(PAYLOAD, other))
                .isInstanceOf(DomainException.class)
                .hasFieldOrPropertyWithValue("code", "BILLING_WEBHOOK_SIGNATURE_INVALID");
        String good = header(SECRET, NOW.getEpochSecond(), PAYLOAD);
        assertThatThrownBy(() -> verifier.verify(PAYLOAD.replace("evt_1", "evt_2"), good)).isInstanceOf(DomainException.class);
    }

    @Test
    void signatureOlderThan300SecondsIsRejected() throws Exception {
        String old = header(SECRET, NOW.getEpochSecond() - 301, PAYLOAD);
        assertThatThrownBy(() -> verifier.verify(PAYLOAD, old)).isInstanceOf(DomainException.class)
                .hasMessageContaining("tolerance");
    }

    @Test
    void missingHeaderOrSecretIsRejected() {
        assertThatThrownBy(() -> verifier.verify(PAYLOAD, null)).isInstanceOf(DomainException.class);
        StripeWebhookVerifier unconfigured = new StripeWebhookVerifier("", 300, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThatThrownBy(() -> unconfigured.verify(PAYLOAD, "t=1,v1=00")).isInstanceOf(DomainException.class);
    }

    @Test
    void commaSeparatedSecretsAcceptEitherEndpointAndNothingElse() throws Exception {
        StripeWebhookVerifier both = new StripeWebhookVerifier(SECRET + ", whsec_connect", 300, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThatCode(() -> both.verify(PAYLOAD, header(SECRET, NOW.getEpochSecond(), PAYLOAD))).doesNotThrowAnyException();
        assertThatCode(() -> both.verify(PAYLOAD, header("whsec_connect", NOW.getEpochSecond(), PAYLOAD))).doesNotThrowAnyException();
        String third = header("whsec_third", NOW.getEpochSecond(), PAYLOAD);
        assertThatThrownBy(() -> both.verify(PAYLOAD, third)).isInstanceOf(DomainException.class);
    }
}
