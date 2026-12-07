package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class KsefPropertiesTest {

    private static final String KEY = key();
    private static final String TEST_URL = "https://api-test.ksef.mf.gov.pl/v2";
    private static final String QR = "https://qr-test.ksef.mf.gov.pl";

    private static String key() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return Base64.getEncoder().encodeToString(k);
    }

    private static KsefProperties props(String mode, boolean allowFake, String baseUrl, String qr, String masterKey) {
        return new KsefProperties(mode, allowFake, URI.create(baseUrl), qr, masterKey, Duration.ofSeconds(30), 20);
    }

    private static KsefProperties bind(Map<String, String> source) {
        return new Binder(new MapConfigurationPropertySource(source)).bindOrCreate("billing.ksef", KsefProperties.class);
    }

    @Test
    void defaultsAreOff() {
        KsefProperties p = bind(Map.of());

        assertThat(p.mode()).isEqualTo("off");
        assertThat(p.off()).isTrue();
        assertThat(p.allowFake()).isFalse();
        assertThat(p.baseUrl()).hasToString(TEST_URL);
        assertThat(p.qrBaseUrl()).isEqualTo(QR);
        assertThat(p.masterKey()).isEmpty();
        assertThat(p.jobDelay()).isEqualTo(Duration.ofSeconds(30));
        assertThat(p.batchSize()).isEqualTo(20);
        // nulls from a partial constructor call fall back to the same defaults
        KsefProperties n = new KsefProperties(null, false, null, null, null, null, 20);
        assertThat(n.mode()).isEqualTo("off");
        assertThat(n.baseUrl()).hasToString(TEST_URL);
        assertThat(n.qrBaseUrl()).isEqualTo(QR);
        assertThat(n.jobDelay()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void prodUrlRefused() {
        assertThatThrownBy(() -> props("test", false, "https://api.ksef.mf.gov.pl/v2", QR, KEY))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("TEST environment only");
        assertThatThrownBy(() -> props("off", false, "https://api.ksef.mf.gov.pl/v2", QR, ""))
                .isInstanceOf(IllegalStateException.class); // refused even while off: it must not be one flag away
        assertThatThrownBy(() -> props("test", false, TEST_URL, "https://qr.ksef.mf.gov.pl", KEY))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("qr-base-url");
    }

    @Test
    void demoUrlRefused() {
        assertThatThrownBy(() -> props("test", false, "https://api-demo.ksef.mf.gov.pl/v2", QR, KEY))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> props("test", false, "http://api-test.ksef.mf.gov.pl/v2", QR, KEY))
                .isInstanceOf(IllegalStateException.class); // plain http to the real host
        assertThatThrownBy(() -> props("test", false, "https://api-test.ksef.mf.gov.pl.evil.example/v2", QR, KEY))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> props("test", false, "/v2", QR, KEY))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("no host");
    }

    @Test
    void loopbackAllowedForStubs() {
        assertThat(props("test", true, "http://localhost:8099/v2", "http://127.0.0.1:8099", KEY).baseUrl().getPort())
                .isEqualTo(8099);
        assertThat(props("test", true, "http://127.0.0.1:1", "http://[::1]:1", KEY).mode()).isEqualTo("test");
        assertThat(props("test", true, "https://localhost:8443/v2", QR, KEY).mode()).isEqualTo("test");
    }

    @Test
    void loopbackNeedsAllowFake() {
        assertThatThrownBy(() -> props("test", false, "http://localhost:8099/v2", QR, KEY))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("allow-fake");
        assertThatThrownBy(() -> props("test", false, TEST_URL, "http://[::1]:1", KEY))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> props("test", true, "ftp://localhost/v2", QR, KEY))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void hostTricksAreRefused() {
        for (String url : new String[] {"https://api-test.ksef.mf.gov.pl@evil.com/v2",
                "https://user:pw@api-test.ksef.mf.gov.pl/v2", "https://api-test.ksef.mf.gov.pl.evil.com/v2",
                "https://api-test.ksef.mf.gov.pl./v2", "https://api-test.ksef.mf.gov.pl:8443/v2",
                "https://evil.com/api-test.ksef.mf.gov.pl", "https://localhost.evil.com/v2"}) {
            assertThatThrownBy(() -> props("test", true, url, QR, KEY)).as(url).isInstanceOf(IllegalStateException.class);
        }
        assertThat(props("test", false, "https://API-TEST.KSEF.MF.GOV.PL/v2", QR, KEY).mode()).isEqualTo("test");
        assertThat(props("test", false, "https://api-test.ksef.mf.gov.pl:443/v2", QR, KEY).mode()).isEqualTo("test");
    }

    @Test
    void fakeNeedsAllowFake() {
        assertThatThrownBy(() -> props("fake", false, TEST_URL, QR, KEY))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("allow-fake");
        assertThat(props("fake", true, TEST_URL, QR, KEY).mode()).isEqualTo("fake");
        assertThat(props(" FAKE ", true, TEST_URL, QR, KEY).mode()).isEqualTo("fake");
        assertThatThrownBy(() -> props("prod", true, TEST_URL, QR, KEY))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("off, fake or test");
    }

    @Test
    void masterKeyRequiredUnlessOff() {
        assertThat(props("off", false, TEST_URL, QR, "").masterKey()).isEmpty();
        assertThatThrownBy(() -> props("test", false, TEST_URL, QR, ""))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("master-key");
        assertThatThrownBy(() -> props("fake", true, TEST_URL, QR, null)).isInstanceOf(IllegalStateException.class);
        String sixteen = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> props("test", false, TEST_URL, QR, sixteen))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("32 bytes")
                .hasMessageNotContaining(sixteen);
        assertThat(props("test", false, TEST_URL, QR, KEY).masterKey()).isEqualTo(KEY);
    }

    @Test
    void toStringNeverPrintsTheKey() {
        assertThat(props("test", false, TEST_URL, QR, KEY).toString()).doesNotContain(KEY).contains("<set>");
        assertThat(props("off", false, TEST_URL, QR, "").toString()).contains("<empty>");
    }

    @Test
    void jobDelayAndBatchSizeMustBeSane() {
        assertThatThrownBy(() -> new KsefProperties("off", false, URI.create(TEST_URL), QR, "", Duration.ZERO, 20))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new KsefProperties("off", false, URI.create(TEST_URL), QR, "", Duration.ofSeconds(1), 0))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new KsefProperties("off", false, URI.create(TEST_URL), QR, "", Duration.ofSeconds(1), 101))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new KsefProperties("off", false, URI.create(TEST_URL), "ht tp://bad", "",
                Duration.ofSeconds(1), 5)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void bindsFromConfiguration() {
        KsefProperties p = bind(Map.of("billing.ksef.mode", "fake", "billing.ksef.allow-fake", "true",
                "billing.ksef.master-key", KEY, "billing.ksef.job-delay", "5s", "billing.ksef.batch-size", "7"));

        assertThat(p.mode()).isEqualTo("fake");
        assertThat(p.jobDelay()).isEqualTo(Duration.ofSeconds(5));
        assertThat(p.batchSize()).isEqualTo(7);
    }
}
