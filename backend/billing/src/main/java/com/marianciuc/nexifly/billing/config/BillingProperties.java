package com.marianciuc.nexifly.billing.config;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code billing.*} settings. Defaults are the accepted project parameters (vault 35 §4, 11 §4, 36 §4). */
@ConfigurationProperties("billing")
public record BillingProperties(
        @DefaultValue Platform platform,
        @DefaultValue Commission commission,
        @DefaultValue Payments payments,
        @DefaultValue Users users,
        @DefaultValue Finance finance) {

    /** The platform operator: issuer of TRANSPORT and COMMISSION invoices. */
    public record Platform(
            @DefaultValue("00000000-0000-0000-0000-000000000001") UUID companyId,
            @DefaultValue("23") BigDecimal transportVatRate) {
    }

    /** Platform commission (ADR-028): base 3 %, category overrides 2–5 %, min 1.00 PLN per order. */
    public record Commission(
            @DefaultValue("3.00") BigDecimal defaultRatePct,
            @DefaultValue("2.00") BigDecimal minRatePct,
            @DefaultValue("5.00") BigDecimal maxRatePct,
            @DefaultValue("1.00") BigDecimal minPerOrder,
            @DefaultValue("23") BigDecimal invoiceVatRate,
            @DefaultValue("14") int invoicePaymentDays) {
    }

    /**
     * @param gateway        {@code auto} (stripe when a secret key is set, otherwise fake), {@code stripe} or {@code fake}
     * @param allowFake      the fake gateway may only run where this is true (profile {@code local}, tests)
     * @param webhookTolerance max age of a Stripe-Signature timestamp (300 s, vault 11 §4.2)
     * @param fakeCheckoutUrl  page the fake gateway sends the buyer to ({@code ?payment=<id>} is appended)
     * @param connectWebhookSecret signing secret of the Connect webhook endpoint (events of connected accounts); optional, the
     *                         endpoint is verified against it as well as against {@code webhookSecret}
     * @param subscriptionReturnUrl page after a plan Checkout ({@code ?checkout=<id>} is appended); the fake gateway sends the buyer there
     */
    public record Payments(
            @DefaultValue("auto") String gateway,
            @DefaultValue("false") boolean allowFake,
            @DefaultValue("") String stripeSecretKey,
            @DefaultValue("") String webhookSecret,
            @DefaultValue("300s") Duration webhookTolerance,
            @DefaultValue("http://localhost:5173/buyer/payments/return") String successUrl,
            @DefaultValue("http://localhost:5173/buyer/payments/return") String cancelUrl,
            @DefaultValue("http://localhost:5173/buyer/payments/stripe") String fakeCheckoutUrl,
            @DefaultValue("30m") Duration sessionTtl,
            @DefaultValue("") String connectWebhookSecret,
            @DefaultValue("http://localhost:3000/company/subscription") String subscriptionReturnUrl) {

        /** {@code connectWebhookSecret} joins {@code webhookSecret} (comma-separated): one verifier accepts both endpoints. */
        public Payments {
            if (connectWebhookSecret != null && !connectWebhookSecret.isBlank()) {
                webhookSecret = webhookSecret == null || webhookSecret.isBlank() ? connectWebhookSecret
                        : webhookSecret + "," + connectWebhookSecret;
            }
        }
    }

    /**
     * users service, for the company billing profile (vault 11 §4.1). Empty base URL disables the call. Timeouts
     * are the commons {@code nexlify.http.*} settings of {@code InternalRestClients}.
     */
    public record Users(@DefaultValue("http://localhost:8081") String baseUrl) {
    }

    public record Finance(@DefaultValue({"4.5", "5.0"}) List<BigDecimal> takeRateTarget) {
    }
}
