package com.marianciuc.nexifly.billing.ksef;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code billing.ksef.*}. KSeF is reached on the TEST environment only: the compact constructor refuses a start with
 * the production or demo host (anything but {@code api-test.ksef.mf.gov.pl} or a loopback stub), {@code fake} without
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
        requireTestHost("billing.ksef.base-url", baseUrl.getScheme(), baseUrl.getHost(), TEST_API_HOST);
        URI qr;
        try {
            qr = URI.create(qrBaseUrl);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("billing.ksef.qr-base-url is not a valid URL");
        }
        requireTestHost("billing.ksef.qr-base-url", qr.getScheme(), qr.getHost(), TEST_QR_HOST);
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

    private static void requireTestHost(String property, String scheme, String host, String testHost) {
        String h = host == null ? null : host.toLowerCase(Locale.ROOT);
        if (h == null) {
            throw new IllegalStateException(property + " has no host");
        }
        if (LOOPBACK.contains(h)) {
            return; // a stub of the tests
        }
        if (!testHost.equals(h) || !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalStateException(property + " must be https://" + testHost + " (or a loopback stub): KSeF is"
                    + " reached on the TEST environment only, not on " + h);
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
