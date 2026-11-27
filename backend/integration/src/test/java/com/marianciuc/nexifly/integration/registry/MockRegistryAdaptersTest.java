package com.marianciuc.nexifly.integration.registry;

import static com.marianciuc.nexifly.integration.registry.RegistryFixtures.AGROPOL;
import static com.marianciuc.nexifly.integration.registry.RegistryFixtures.AGROPOL_IBAN;
import static com.marianciuc.nexifly.integration.registry.RegistryFixtures.CLOCK;
import static com.marianciuc.nexifly.integration.registry.RegistryFixtures.LIKWIDATOR;
import static com.marianciuc.nexifly.integration.registry.RegistryFixtures.POMORZE;
import static com.marianciuc.nexifly.integration.registry.RegistryFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ExecutorService;

import com.marianciuc.nexifly.integration.registry.RegistryRecord.Representative;
import com.marianciuc.nexifly.integration.registry.RegistryResult.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** T-KYB-02 / T-INT-10: the WireMock-style stubs translate into the canonical record (note 24 §5.5). */
class MockRegistryAdaptersTest {

    private final ExecutorService executor = RegistryFixtures.virtualThreads();
    private final LocalDate today = LocalDate.now(CLOCK);

    @AfterEach
    void close() {
        executor.shutdownNow();
    }

    private List<RegistryResult> check(String nip, String iban) {
        return RegistryFixtures.runner(RegistryFixtures.mockTransports(null), new RegistryFixtures.MapCache(), executor)
                .check(nip, iban, false);
    }

    @Test
    void agroPolIsActiveWhitelistedJointStockCompanyWithItsBoard() {
        List<RegistryResult> results = check(AGROPOL, AGROPOL_IBAN);

        assertThat(results).extracting(RegistryResult::registry)
                .containsExactly(RegistryName.VAT_WHITELIST, RegistryName.REGON, RegistryName.KRS, RegistryName.VIES);
        assertThat(results).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo(Status.FOUND);
            assertThat(r.mode()).isEqualTo("MOCK");
        });
        RegistryRecord wl = result(results, RegistryName.VAT_WHITELIST).record();
        assertThat(wl.statusVat()).isEqualTo("Czynny");
        assertThat(wl.ibans()).containsExactly(AGROPOL_IBAN);
        assertThat(wl.ibanAssigned()).isTrue();
        assertThat(wl.address().postalCode()).isEqualTo("70-001");
        RegistryRecord regon = result(results, RegistryName.REGON).record();
        assertThat(regon.legalName()).isEqualTo("Agro-Pol S.A.");
        assertThat(regon.regon()).isEqualTo("327122903");
        assertThat(regon.pkd()).isEqualTo("46.90.Z");
        assertThat(regon.startDate()).isEqualTo(today.minusYears(12));
        assertThat(regon.active()).isTrue();
        RegistryRecord krs = result(results, RegistryName.KRS).record();
        assertThat(krs.krs()).isEqualTo("0000345678");
        assertThat(krs.legalForm()).isEqualTo("S.A.");
        assertThat(krs.flags()).isEmpty();
        assertThat(krs.representatives()).extracting(Representative::firstName, Representative::lastName)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Piotr", "Rolny"),
                        org.assertj.core.groups.Tuple.tuple("Anna", "Zielińska"));
        assertThat(result(results, RegistryName.VIES).record().vatEuValid()).isTrue();
    }

    @Test
    void foreignIbanOfAKnownCompanyIsNotOnTheList() {
        RegistryRecord wl = result(check(AGROPOL, "PL61109010140000071219812874"), RegistryName.VAT_WHITELIST).record();
        assertThat(wl.ibanAssigned()).isFalse();
        assertThat(wl.ibans()).containsExactly(AGROPOL_IBAN);
    }

    @Test
    void likwidatorIsInLiquidationAndPomorzeBudIsYoung() {
        assertThat(result(check(LIKWIDATOR, null), RegistryName.KRS).record().flags()).containsExactly("LIQUIDATION");
        assertThat(result(check(POMORZE, null), RegistryName.REGON).record().startDate()).isEqualTo(today.minusMonths(8));
    }

    @Test
    void unknownNipsFollowTheSuffixRules() {
        // …13: IBAN not on the white list
        assertThat(result(check("1234567813", "PL10105000997603123456789123"), RegistryName.VAT_WHITELIST).record()
                .ibanAssigned()).isFalse();
        // any other: clean active company, the IBAN is on the list unless it ends with 0000
        List<RegistryResult> clean = check("6760000055", "PL10105000997603123456789123");
        assertThat(result(clean, RegistryName.VAT_WHITELIST).record().ibanAssigned()).isTrue();
        assertThat(result(clean, RegistryName.KRS).status()).isEqualTo(Status.FOUND);
        // …77: VIES invalid
        assertThat(result(check("1234567877", null), RegistryName.VIES).record().vatEuValid()).isFalse();
        // …68: sole trader, CEIDG ZAWIESZONY instead of KRS
        List<RegistryResult> jdg = check("1234567868", null);
        assertThat(jdg).extracting(RegistryResult::registry).contains(RegistryName.CEIDG).doesNotContain(RegistryName.KRS);
        RegistryRecord ceidg = result(jdg, RegistryName.CEIDG).record();
        assertThat(ceidg.active()).isFalse();
        assertThat(ceidg.flags()).containsExactly("SUSPENDED");
        assertThat(ceidg.representatives().getFirst().lastName()).isEqualTo("Kowalski");
    }

    @Test
    void whiteListTimeoutBecomesUnavailableWithinTheTimeout() {
        long t0 = System.nanoTime();
        List<RegistryResult> results = check("1234567899", null);
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(3_000);
        RegistryResult wl = result(results, RegistryName.VAT_WHITELIST);
        assertThat(wl.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(wl.error()).isEqualTo("TIMEOUT");
        assertThat(result(results, RegistryName.REGON).status()).isEqualTo(Status.FOUND);
    }

    @Test
    void overrideDirectoryChangesAFixture(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("agropol-vat.json"), """
                {"mappings":[{"request":{"method":"GET","urlPath":"/api/search/nip/7122903451"},
                  "response":{"status":200,"jsonBody":{"result":{"subject":{"name":"AGRO-POL S.A.","nip":"7122903451",
                    "statusVat":"Zwolniony","regon":"327122903","krs":"0000345678",
                    "workingAddress":"UL. ROLNICZA 7, 70-001 SZCZECIN","accountNumbers":["84101010230000261395123456"]}}}}}]}
                """);
        RegistryRecord wl = result(RegistryFixtures.runner(RegistryFixtures.mockTransports(dir.toString()),
                new RegistryFixtures.MapCache(), executor).check(AGROPOL, AGROPOL_IBAN, true), RegistryName.VAT_WHITELIST).record();
        assertThat(wl.statusVat()).isEqualTo("Zwolniony");
    }

    @Test
    void templatingRendersRelativeDates() {
        var mock = new com.marianciuc.nexifly.integration.registry.adapter.MockRegistryTransport(RegistryFixtures.JSON, CLOCK, null);
        var reply = mock.get(RegistryName.REGON, "/bir/regon/" + POMORZE);
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).contains("\"dataRozpoczeciaDzialalnosci\":\"" + today.minusMonths(8) + "\"");
    }
}
