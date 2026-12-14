package com.marianciuc.nexifly.integration.registry;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.registry.adapter.Bir1RegonTransport;
import com.marianciuc.nexifly.integration.registry.adapter.LiveRegistryTransport;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryAdapters;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryTransports;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * BL-54 / WS-9: the LIVE adapters against the real public, key-less registries (read-only GETs). Excluded from {@code test}
 * and {@code check}; run on demand with {@code ./gradlew liveTest}. Subject: ORLEN S.A. (NIP 7740001454,
 * KRS 0000028860), a listed company whose registry entries are public. URLs are the ones of application.yaml;
 * REGON goes to the GUS BIR1 test environment with the public test key (as the `local` profile does).
 */
@Tag("live")
class LiveRegistriesSmokeTest {

    private static final String ORLEN_NIP = "7740001454";
    private static final String ORLEN_KRS = "0000028860";
    /** GUS BIR1 test environment and GUS's published test key (anonymised copy of the register). */
    private static final String BIR1_TEST_URL = "https://wyszukiwarkaregontest.stat.gov.pl/wsBIR/UslugaBIRzewnPubl.svc";
    private static final String BIR1_TEST_KEY = "abcde12345abcde12345";
    private static final String ORLEN_IBAN = "PL30102010260000140203550589";   // published on the white list

    private final RegistryTransports t = new RegistryTransports(
            new IntegrationProperties.Registries("LIVE", List.of("VAT_WHITELIST", "KRS", "VIES", "REGON"),
                    Duration.ofSeconds(10), null, null, null, Map.of("REGON", BIR1_TEST_URL), BIR1_TEST_KEY),
            null,
            new LiveRegistryTransport(Map.of(
                    "VAT_WHITELIST", IntegrationProperties.DEFAULT_VAT_WHITELIST_URL,
                    "KRS", "https://api-krs.ms.gov.pl",
                    "VIES", "https://ec.europa.eu"), Duration.ofSeconds(10),
                    new Bir1RegonTransport(BIR1_TEST_URL, BIR1_TEST_KEY, Duration.ofSeconds(10), Duration.ofMinutes(50),
                            Clock.systemUTC(), RegistryFixtures.JSON)));
    private final Clock clock = Clock.systemUTC();

    @Test
    void whiteList() {
        var adapter = new RegistryAdapters.WhiteListAdapter(t, RegistryFixtures.JSON, clock);

        RegistryRecord r = adapter.check(ORLEN_NIP, ORLEN_IBAN).orElseThrow();

        System.out.println("VAT_WHITELIST LIVE: " + r);
        assertThat(r.legalName()).isEqualTo("ORLEN SPÓŁKA AKCYJNA");
        assertThat(r.statusVat()).isEqualTo("Czynny");
        assertThat(r.regon()).isEqualTo("610188201");
        assertThat(r.krs()).isEqualTo(ORLEN_KRS);
        assertThat(r.active()).isTrue();
        assertThat(r.ibanAssigned()).isTrue();
        assertThat(r.address().postalCode()).isEqualTo("09-411");
        assertThat(r.address().city()).isEqualTo("Płock");
        assertThat(adapter.check("1234563218", null)).isEmpty();          // valid checksum, no such taxpayer
    }

    @Test
    void krs() {
        var adapter = new RegistryAdapters.KrsAdapter(t, RegistryFixtures.JSON, clock);

        RegistryRecord r = adapter.extract(ORLEN_KRS).orElseThrow();

        System.out.println("KRS LIVE: " + r);
        assertThat(r.legalName()).isEqualTo("ORLEN SPÓŁKA AKCYJNA");
        assertThat(r.legalForm()).isEqualTo("S.A.");
        assertThat(r.krs()).isEqualTo(ORLEN_KRS);
        assertThat(r.regon()).isEqualTo("610188201");                    // KRS reports 14 digits, canonical is 9
        assertThat(r.startDate()).hasToString("2001-07-19");             // KRS writes dd.MM.yyyy
        assertThat(r.address().street()).isEqualTo("Chemików 7");        // ulica + nrDomu
        assertThat(r.address().postalCode()).isEqualTo("09-411");
        assertThat(r.address().city()).isEqualTo("Płock");
        assertThat(r.active()).isTrue();
        assertThat(r.representatives()).isNotEmpty();
        assertThat(r.flags()).isEmpty();
        assertThat(adapter.extract("0000000001")).isEmpty();               // 404
    }

    @Test
    void vies() {
        var adapter = new RegistryAdapters.ViesAdapter(t, RegistryFixtures.JSON, clock);

        RegistryRecord r = adapter.check(ORLEN_NIP).orElseThrow();

        System.out.println("VIES LIVE: " + r);
        assertThat(r.vatEuValid()).isTrue();
        assertThat(r.legalName()).isEqualTo("ORLEN SPÓŁKA AKCYJNA");
        assertThat(adapter.check("1234563218").orElseThrow().vatEuValid()).isFalse();
    }

    @Test
    void regonBir1TestEnvironment() {
        var adapter = new RegistryAdapters.RegonAdapter(t, RegistryFixtures.JSON, clock);
        assertThat(t.mode(RegistryName.REGON)).isEqualTo("LIVE");

        long t0 = System.nanoTime();
        RegistryRecord r = adapter.find(ORLEN_NIP).orElseThrow();
        long t1 = System.nanoTime();
        adapter.find(ORLEN_NIP);                                        // session reused: no Zaloguj
        long t2 = System.nanoTime();

        System.out.printf("REGON LIVE (BIR1 test env): first %d ms (login), second %d ms (session reused): %s%n",
                (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, r);
        assertThat(java.time.Duration.ofNanos(t1 - t0)).isLessThan(Duration.ofSeconds(10));   // registries.timeout
        assertThat(r.regon()).isEqualTo("610188201");
        assertThat(r.krs()).isEqualTo(ORLEN_KRS);
        assertThat(r.entityType()).isEqualTo("P");
        assertThat(r.legalForm()).isEqualTo("S.A.");
        assertThat(r.legalName()).contains("ORLEN");
        assertThat(r.pkd()).matches("\\d{2}\\.\\d{2}\\.[A-Z]");
        assertThat(r.startDate()).isNotNull();
        assertThat(r.address().postalCode()).isEqualTo("09-411");
        assertThat(r.active()).isTrue();
        assertThat(adapter.find("1234563218")).isEmpty();                // ErrorCode 4
        t.close();                                                      // Wyloguj
    }
}
