package com.marianciuc.nexifly.integration.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

@ConfigurationProperties("nexlify.integration")
public record IntegrationProperties(
        String inventoryUrl,
        String ordersUrl,
        String billingUrl,
        Duration domainTimeout,
        String secretKek,
        @Name("import") Import importing,
        Webhooks webhooks) {

    public IntegrationProperties {
        inventoryUrl = inventoryUrl == null ? "http://localhost:8083" : inventoryUrl;
        ordersUrl = ordersUrl == null ? "http://localhost:8082" : ordersUrl;
        billingUrl = billingUrl == null ? "http://localhost:8085" : billingUrl;
        domainTimeout = domainTimeout == null ? Duration.ofSeconds(10) : domainTimeout;
        importing = importing == null ? new Import(null, null, null, null) : importing;
        webhooks = webhooks == null ? new Webhooks(null, null, null, null, null) : webhooks;
    }

    public record Import(Long maxBytes, Integer maxRows, List<Duration> retryDelays, Integer unavailableThreshold) {
        public Import {
            maxBytes = maxBytes == null ? 10L * 1024 * 1024 : maxBytes;
            maxRows = maxRows == null ? 5000 : maxRows;
            retryDelays = retryDelays == null
                    ? List.of(Duration.ofSeconds(2), Duration.ofSeconds(10), Duration.ofSeconds(60))
                    : List.copyOf(retryDelays);
            unavailableThreshold = unavailableThreshold == null ? 3 : unavailableThreshold;
        }
    }

    public record Webhooks(Integer maxAttempts, Duration timeout, Integer disableAfterFailures,
                           List<String> allowedHosts, Boolean allowHttp) {
        public Webhooks {
            maxAttempts = maxAttempts == null ? 8 : maxAttempts;
            timeout = timeout == null ? Duration.ofSeconds(5) : timeout;
            disableAfterFailures = disableAfterFailures == null ? 20 : disableAfterFailures;
            allowedHosts = allowedHosts == null ? List.of() : List.copyOf(allowedHosts);
            allowHttp = allowHttp != null && allowHttp;
        }
    }
}
