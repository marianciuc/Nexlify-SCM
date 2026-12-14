package com.marianciuc.nexifly.billing.ksef;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code billing.ksef.*}. KSeF is reached on the TEST environment only: the compact constructor refuses a start with
 * the production or demo host (anything but {@code api-test.ksef.mf.gov.pl} or, with {@code allow-fake}, a loopback stub), {@code fake} without
 * {@code allow-fake}, and a missing or malformed master key unless {@code mode=off}.
 *
 * @param mode      {@code off} (default), {@code fake} (in-process gateway) or {@code test} (api-test.ksef.mf.gov.pl)
 * @param masterKey base64 of 32 bytes; never printed ({@link #toString()} hides it)
 */
@ConfigurationProperties("billing.ksef")
public record KsefProperties(
        @DefaultValue("off") String mode,
        @DefaultValue("false") boolean allowFake,
        @DefaultValue("https://api-test.ksef.mf.gov.pl/v2") URI baseUrl,
        @DefaultValue("https://qr-test.ksef.mf.gov.pl") String qrBaseUrl,
        @DefaultValue("") String masterKey,
        @DefaultValue("30s") Duration jobDelay,
        @DefaultValue("20") int batchSize) {

    public static final String MODE_OFF = "off";
    public static final String MODE_FAKE = "fake";
    public static final String MODE_TEST = "test";
    static final String TEST_API_HOST = "api-test.ksef.mf.gov.pl";
    static final String TEST_QR_HOST = "qr-test.ksef.mf.gov.pl";
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    private static final int MAX_BATCH = 100;

    public KsefProperties {
        mode = mode == null || mode.isBlank() ? MODE_OFF : mode.trim().toLowerCase(Locale.ROOT);
        baseUrl = baseUrl == null ? URI.create("https://api-test.ksef.mf.gov.pl/v2") : baseUrl;
        qrBaseUrl = qrBaseUrl == null || qrBaseUrl.isBlank() ? "https://qr-test.ksef.mf.gov.pl" : qrBaseUrl.trim();
        masterKey = masterKey == null ? "" : masterKey.trim();
        jobDelay = jobDelay == null ? Duration.ofSeconds(30) : jobDelay;
        if (!Set.of(MODE_OFF, MODE_FAKE, MODE_TEST).contains(mode)) {
            throw new IllegalStateException("billing.ksef.mode must be off, fake or test, not '" + mode + "'");
        }
        if (MODE_FAKE.equals(mode) && !allowFake) {
            throw new IllegalStateException("billing.ksef.mode=fake needs billing.ksef.allow-fake=true"
                    + " (the fake gateway is for the local profile and tests only)");
        }
        requireTestHost("billing.ksef.base-url", baseUrl, TEST_API_HOST, allowFake);
        URI qr;
        try {
            qr = URI.create(qrBaseUrl);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("billing.ksef.qr-base-url is not a valid URL");
        }
        requireTestHost("billing.ksef.qr-base-url", qr, TEST_QR_HOST, allowFake);
        if (jobDelay.isNegative() || jobDelay.isZero()) {
            throw new IllegalStateException("billing.ksef.job-delay must be positive");
        }
        if (batchSize < 1 || batchSize > MAX_BATCH) {
            throw new IllegalStateException("billing.ksef.batch-size must be between 1 and " + MAX_BATCH);
        }
        if (!MODE_OFF.equals(mode)) {
            if (masterKey.isEmpty()) {
                throw new IllegalStateException("billing.ksef.master-key (BILLING_KSEF_MASTER_KEY) is required unless"
                        + " billing.ksef.mode=off");
            }
            try {
                KsefCipher.decodeKey(masterKey);
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("billing.ksef.master-key is invalid: " + e.getMessage());
            }
        }
    }

    /**
     * The TEST host: https on the default port, no user info. A loopback stub: http or https, and only where
     * {@code allow-fake} is on, so a production stand with {@code mode=test} cannot be pointed at localhost.
     */
    private static void requireTestHost(String property, URI uri, String testHost, boolean allowFake) {
        String h = uri.getHost() == null ? null : uri.getHost().toLowerCase(Locale.ROOT);
        if (h == null) {
            throw new IllegalStateException(property + " has no host");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (uri.getRawUserInfo() != null) {
            throw new IllegalStateException(property + " must not carry user info");
        }
        if (LOOPBACK.contains(h)) {
            if (!allowFake || !(scheme.equals("http") || scheme.equals("https"))) {
                throw new IllegalStateException(property + " may point at a loopback stub only with http(s) and"
                        + " billing.ksef.allow-fake=true");
            }
            return;
        }
        if (!testHost.equals(h) || !"https".equals(scheme) || (uri.getPort() != -1 && uri.getPort() != 443)) {
            throw new IllegalStateException(property + " must be https://" + testHost + " on the default port (or a"
                    + " loopback stub with allow-fake): KSeF is reached on the TEST environment only, not on " + h);
        }
    }

    public boolean off() {
        return MODE_OFF.equals(mode);
    }

    @Override
    public String toString() {
        return "KsefProperties[mode=" + mode + ", allowFake=" + allowFake + ", baseUrl=" + baseUrl + ", qrBaseUrl="
                + qrBaseUrl + ", masterKey=" + (masterKey.isEmpty() ? "<empty>" : "<set>") + ", jobDelay=" + jobDelay
                + ", batchSize=" + batchSize + "]";
    }
}
