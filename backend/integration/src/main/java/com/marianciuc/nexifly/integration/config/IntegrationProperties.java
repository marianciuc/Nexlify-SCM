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
        String usersUrl,
        Duration domainTimeout,
        String secretKek,
        @Name("import") Import importing,
        Webhooks webhooks,
        Registries registries) {

    public IntegrationProperties {
        inventoryUrl = inventoryUrl == null ? "http://localhost:8083" : inventoryUrl;
        ordersUrl = ordersUrl == null ? "http://localhost:8082" : ordersUrl;
        billingUrl = billingUrl == null ? "http://localhost:8085" : billingUrl;
        usersUrl = usersUrl == null ? "http://localhost:8081" : usersUrl;
        domainTimeout = domainTimeout == null ? Duration.ofSeconds(10) : domainTimeout;
        importing = importing == null ? new Import(null, null, null, null) : importing;
        webhooks = webhooks == null ? new Webhooks(null, null, null, null, null) : webhooks;
        registries = registries == null ? new Registries(null, null, null, null, null, null, null, null) : registries;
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

    /**
     * KYB registry adapters (note 24 §5.5, note 37 §2, ADR-030).
     *
     * @param mode          MOCK (stand default: WireMock-style stubs, OQ-9) or LIVE (public APIs only, off by default)
     * @param liveRegistries registries that really go LIVE in LIVE mode; the rest (CEIDG: token) stay MOCK. REGON is
     *                      dropped from the list when no BIR1 key / URL is configured
     * @param timeout       per-registry call timeout; exceeded → UNAVAILABLE (+15 points in users)
     * @param cacheTtl      cache of FOUND/NOT_FOUND answers (24 h); UNAVAILABLE is never cached
     * @param staleAfter    a RUNNING check older than this is re-executed by the sweeper (crash recovery)
     * @param mockFixturesDir optional directory with stub files overriding the classpath ones ("mutable fixtures")
     * @param liveUrls      LIVE base URLs = the SSRF allow-list (A10): adapters never build hosts from input; REGON =
     *                      the BIR1 service URL
     * @param regonKey      GUS BIR1 user key (env {@code NEXLIFY_REGISTRIES_REGON_KEY}; the `local` profile uses GUS's
     *                      published test key against the test environment)
     */
    /**
     * White list of VAT taxpayers: production API of the Ministry of Finance since 15 Oct 2026 (the old
     * {@code wl-api.mf.gov.pl} host was announced to stop on 1 Dec 2026). Test: {@code wykazpodatnikowvat-test.mf.gov.pl}.
     */
    public static final String DEFAULT_VAT_WHITELIST_URL = "https://wykazpodatnikowvat.mf.gov.pl";

    public record Registries(String mode, List<String> liveRegistries, Duration timeout, Duration cacheTtl,
                             Duration staleAfter, String mockFixturesDir, java.util.Map<String, String> liveUrls,
                             String regonKey) {
        public Registries {
            mode = mode == null || mode.isBlank() ? "MOCK" : mode.trim().toUpperCase();
            liveRegistries = liveRegistries == null ? List.of("VAT_WHITELIST", "KRS", "VIES", "REGON")
                    : List.copyOf(liveRegistries);
            timeout = timeout == null ? Duration.ofSeconds(10) : timeout;
            cacheTtl = cacheTtl == null ? Duration.ofHours(24) : cacheTtl;
            staleAfter = staleAfter == null ? Duration.ofMinutes(2) : staleAfter;
            mockFixturesDir = mockFixturesDir == null || mockFixturesDir.isBlank() ? null : mockFixturesDir;
            java.util.Map<String, String> urls = new java.util.LinkedHashMap<>(java.util.Map.of(
                    "VAT_WHITELIST", DEFAULT_VAT_WHITELIST_URL,
                    "KRS", "https://api-krs.ms.gov.pl",
                    "VIES", "https://ec.europa.eu"));
            if (liveUrls != null) {
                urls.putAll(liveUrls);
            }
            urls.values().removeIf(v -> v == null || v.isBlank());
            // the white list docs publish the base as ".../api/"; the adapter appends "/api/search/..." itself
            urls.computeIfPresent("VAT_WHITELIST", (k, v) -> v.trim().replaceAll("/+$", "").replaceAll("/api$", ""));
            liveUrls = java.util.Map.copyOf(urls);
            regonKey = regonKey == null || regonKey.isBlank() ? null : regonKey.trim();
            if (regonKey == null || !liveUrls.containsKey("REGON")) {
                liveRegistries = liveRegistries.stream().filter(r -> !"REGON".equals(r)).toList();
            }
        }

        public boolean regonLive() {
            return regonKey != null && liveUrls.containsKey("REGON");
        }

        public boolean live() {
            return "LIVE".equals(mode);
        }
    }
}
