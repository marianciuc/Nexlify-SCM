package com.marianciuc.nexifly.users;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import com.marianciuc.nexifly.users.domain.RiskTier;
import com.marianciuc.nexifly.users.kyb.KybScoring;
import com.marianciuc.nexifly.users.kyb.RegistryRecord;
import com.marianciuc.nexifly.users.support.Nip;
import com.marianciuc.nexifly.users.support.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** T-KYB-01 (NIP checksum), T-KYB-03 (scoring), vault 03 §2 role/capability compatibility. */
class DomainRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);

    @ParameterizedTest
    @CsvSource({"5833012343,true", "7122903451,true", "PL 583-301-23-43,true", "5833012344,false", "123,false",
            "1234567890,false", "5252812355,true"})
    void nipChecksum(String nip, boolean valid) {
        assertThat(Nip.isValid(nip)).isEqualTo(valid);
    }

    @Test
    void pomorzeBudExampleIs20PointsMedium() {
        RegistryRecord r = record(TODAY.minusMonths(8), Set.of(), List.of("Karol Pomorski"), "Czynny");
        KybScoring.Result result = KybScoring.score(r, new KybScoring.Input("Pomorze Bud sp. z o.o.", "81-350",
                Set.of("BUY", "SELL"), "PL20102055581111123456789012", false, "Anna Zakupy", true, TODAY));
        assertThat(result.points()).isEqualTo(20);
        assertThat(result.tier()).isEqualTo(RiskTier.MEDIUM);
        assertThat(result.flagCodes()).containsExactly("YOUNG_COMPANY");
        assertThat(result.blockingFlag()).isNull();
    }

    @Test
    void liquidationIsBlocking() {
        RegistryRecord r = record(TODAY.minusYears(5), Set.of("LIQUIDATION"), List.of("Jan Kowal"), "Czynny");
        KybScoring.Result result = KybScoring.score(r, new KybScoring.Input("Pomorze Bud sp. z o.o.", "81-350",
                Set.of("BUY"), null, false, "Jan Kowal", false, TODAY));
        assertThat(result.tier()).isEqualTo(RiskTier.HIGH);
        assertThat(result.blockingFlag().code()).isEqualTo("LIQUIDATION_OR_INSOLVENCY");
    }

    @Test
    void sellerWithoutActiveVatAndForeignIbanAndNoPowerOfAttorney() {
        RegistryRecord r = record(TODAY.minusYears(5), Set.of(), List.of("Jan Kowal"), "Zwolniony");
        KybScoring.Result result = KybScoring.score(r, new KybScoring.Input("Pomorze Bud", "81-350", Set.of("SELL"),
                "PL00000000000000000000000000", false, "Ktoś Inny", false, TODAY));
        assertThat(result.flagCodes()).containsExactlyInAnyOrder("VAT_NOT_ACTIVE_SELLER", "IBAN_NOT_WHITELISTED",
                "NOT_REPRESENTATIVE");
        assertThat(result.points()).isEqualTo(120);
    }

    @Test
    void roleCapabilityCompatibility() {
        assertThat(Role.PURCHASER.allowedFor(Set.of("BUY"))).isTrue();
        assertThat(Role.SALES_MANAGER.allowedFor(Set.of("BUY"))).isFalse();
        assertThat(Role.COMPANY_FINANCE.allowedFor(Set.of("SELL"))).isTrue();
        assertThat(Role.DRIVER.allowedFor(Set.of("PLATFORM"))).isFalse();
        assertThat(Role.DRIVER.allowedFor(Set.of("PLATFORM", "CARRY"))).isTrue();
        assertThat(Role.COMPANY_ADMIN.allowedFor(Set.of())).isTrue();
        assertThat(Role.parse("ROLE_buyer")).contains(Role.PURCHASER);
        assertThat(Role.parse("VER")).contains(Role.VERIFICATION_OFFICER);
        assertThat(Role.parse("ADMIN")).isEmpty();
    }

    private static RegistryRecord record(LocalDate start, Set<String> flags, List<String> reps, String vat) {
        return new RegistryRecord("5830000026", true, true, "Pomorze Bud sp. z o.o.", "sp. z o.o.", "ul. Portowa 3",
                "81-350", "Gdynia", "220000000", "0000678901", "46.90.Z", start, vat,
                Set.of("PL20102055581111123456789012"), reps, flags, true, Set.of());
    }
}
