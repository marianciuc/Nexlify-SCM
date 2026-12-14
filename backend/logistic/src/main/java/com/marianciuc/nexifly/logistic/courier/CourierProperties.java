package com.marianciuc.nexifly.logistic.courier;

import java.math.BigDecimal;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code logistics.courier.*} (WS-7). Live InPost only when both {@code token} and {@code organization-id} are set (env
 * {@code INPOST_SHIPX_TOKEN}, {@code INPOST_SHIPX_ORGANIZATION_ID}); otherwise the Fake carrier serves.
 *
 * @param pricePerLabel zloty net per label, recorded in {@code courier_label_charges} on the first label download
 */
@ConfigurationProperties("logistics.courier")
public record CourierProperties(
        @DefaultValue("2.50") BigDecimal pricePerLabel,
        @DefaultValue InPost inpost,
        @DefaultValue Fake fake,
        @DefaultValue Poll poll) {

    public CourierProperties {
        if (pricePerLabel == null || pricePerLabel.signum() < 0 || pricePerLabel.compareTo(BigDecimal.valueOf(1000)) > 0) {
            throw new IllegalArgumentException("logistics.courier.price-per-label must be between 0 and 1000");
        }
    }

    public record InPost(
            @DefaultValue("https://sandbox-api-shipx-pl.easypack24.net") String baseUrl,
            String token,
            String organizationId,
            @DefaultValue("PT5S") Duration connectTimeout,
            @DefaultValue("PT20S") Duration requestTimeout) {

        public boolean configured() {
            return token != null && !token.isBlank() && organizationId != null && !organizationId.isBlank();
        }

        @Override
        public String toString() {
            return "InPost[baseUrl=" + baseUrl + ", configured=" + configured() + "]";
        }
    }

    /** @param confirmDelay how long a Fake parcel stays "created" before it is "confirmed" with a tracking number */
    public record Fake(@DefaultValue("PT2S") Duration confirmDelay) {
    }

    /** Bounded poll of live shipments (spec §5.5): at most {@code batch} per run, exponential delay base..max. */
    public record Poll(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("PT30S") Duration interval,
            @DefaultValue("20") int batch,
            @DefaultValue("PT30S") Duration baseDelay,
            @DefaultValue("PT30M") Duration maxDelay,
            @DefaultValue("40") int maxAttempts) {
    }
}
