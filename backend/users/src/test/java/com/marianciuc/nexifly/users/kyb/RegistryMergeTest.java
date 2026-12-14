package com.marianciuc.nexifly.users.kyb;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import com.marianciuc.nexifly.users.domain.RiskTier;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi.Address;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi.Record;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi.Representative;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi.Result;
import com.marianciuc.nexifly.users.kyb.registry.RegistryMerge;
import org.junit.jupiter.api.Test;

/** Integration's per-registry answers → the record KYB scores (note 37 §5); unavailable registries never count against. */
class RegistryMergeTest {

    static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
    static final Instant AT = Instant.parse("2026-11-26T10:00:00Z");
    static final String IBAN = "PL20102055581111123456789012";

    static Result found(String registry, Record r) {
        return new Result(registry, "FOUND", "MOCK", AT, false, r, null);
    }

    static Result unavailable(String registry) {
        return new Result(registry, "UNAVAILABLE", "MOCK", AT, false, null, "TIMEOUT");
    }

    static Record wl() {
        return new Record(true, true, "POMORZE BUD SP. Z O.O.", null, new Address("ul. Portowa 3", "81-350", "Gdynia"),
                "325830000", "0000678901", null, null, null, "Czynny", List.of(IBAN), true, null, null, null, null);
    }

    static Record regon() {
        return new Record(true, true, "Pomorze Bud sp. z o.o.", "sp. z o.o.", new Address("ul. Portowa 3", "81-350", "Gdynia"),
                "325830000", "0000678901", "46.90.Z", TODAY.minusMonths(8), null, null, null, null, null, null, null, "P");
    }

    static Record krs(List<String> flags) {
        return new Record(true, true, "POMORZE BUD SP. Z O.O.", "sp. z o.o.", null, null, "0000678901", null, null, null,
                null, null, null, List.of(new Representative("Karol", "Pomorski", "PREZES ZARZĄDU")), flags, null, null);
    }

    static Record vies() {
        return new Record(true, null, null, null, null, null, null, null, null, null, null, null, null, null, null, true, null);
    }

    static KybScoring.Input input(Set<String> caps) {
        return new KybScoring.Input("Pomorze Bud sp. z o.o.", "81-350", caps, IBAN, false, "Ewa Zakupowa", true, TODAY);
    }

    @Test
    void pomorzeBudExampleIsTwentyPointsMedium() {
        RegistryRecord r = RegistryMerge.merge("5830000026", List.of(found("VAT_WHITELIST", wl()), found("REGON", regon()),
                found("KRS", krs(List.of())), found("VIES", vies())));

        assertThat(r.legalName()).isEqualTo("Pomorze Bud sp. z o.o.");
        assertThat(r.representatives()).containsExactly("Karol Pomorski");
        assertThat(r.ibanWhitelisted(IBAN)).isTrue();
        assertThat(r.unavailableRegistries()).isEmpty();
        KybScoring.Result s = KybScoring.score(r, input(Set.of("BUY", "SELL")));
        assertThat(s.points()).isEqualTo(20);
        assertThat(s.tier()).isEqualTo(RiskTier.MEDIUM);
    }

    @Test
    void unavailableWhiteListCostsFifteenButNoVatOrIbanPenalty() {
        RegistryRecord r = RegistryMerge.merge("5830000026", List.of(unavailable("VAT_WHITELIST"), found("REGON", regon()),
                found("KRS", krs(List.of())), found("VIES", vies())));

        assertThat(r.unavailableRegistries()).containsExactly("VAT_WHITELIST");
        assertThat(r.statusVat()).isNull();
        KybScoring.Result s = KybScoring.score(r, input(Set.of("SELL")));
        assertThat(s.flagCodes()).containsExactlyInAnyOrder("REGISTRY_UNAVAILABLE", "YOUNG_COMPANY");
        assertThat(s.points()).isEqualTo(35);
    }

    @Test
    void krsNotFoundAndLiquidationAreBlocking() {
        RegistryRecord missing = RegistryMerge.merge("5830000026", List.of(found("VAT_WHITELIST", wl()), found("REGON", regon()),
                new Result("KRS", "NOT_FOUND", "MOCK", AT, false, null, null), found("VIES", vies())));
        assertThat(missing.found()).isFalse();
        assertThat(KybScoring.score(missing, input(Set.of("BUY"))).blockingFlag().code()).isEqualTo("REGISTRY_INACTIVE");

        RegistryRecord liquidation = RegistryMerge.merge("5830000026", List.of(found("VAT_WHITELIST", wl()),
                found("REGON", regon()), found("KRS", krs(List.of("LIQUIDATION"))), found("VIES", vies())));
        assertThat(KybScoring.score(liquidation, input(Set.of("BUY"))).flagCodes()).contains("LIQUIDATION_OR_INSOLVENCY");
    }

    @Test
    void ceidgAnswersAreShownOnTheKrsCard() {
        RegistryRecord r = RegistryMerge.merge("1234567868", List.of(found("VAT_WHITELIST", wl()), found("REGON", regon()),
                unavailable("CEIDG"), found("VIES", vies())));
        assertThat(r.unavailableRegistries()).containsExactly("KRS");
    }
}
