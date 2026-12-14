package com.marianciuc.nexifly.users.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.marianciuc.nexifly.users.auth.CompanyCapabilities;
import com.marianciuc.nexifly.users.support.Role;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;

/** T-USR / T-KYB (BL-42 coverage gap): pure domain rules of the users service, no Spring context. */
class UsersDomainTest {

    @ParameterizedTest
    @CsvSource({"0,LOW", "19,LOW", "20,MEDIUM", "59,MEDIUM", "60,HIGH", "100,HIGH"})
    void riskTierFromPointsUsesThe20And60Thresholds(int points, RiskTier tier) {
        assertThat(RiskTier.fromPoints(points)).isEqualTo(tier);
    }

    @Test
    void accountStatusIsBlockedOverTheKybStatus() {
        Company c = new Company();
        assertThat(c.accountStatus()).isEqualTo("NOT_VERIFIED");
        c.setStatus(KybStatus.values()[KybStatus.values().length - 1]);
        assertThat(c.accountStatus()).isEqualTo(c.getStatus().name());
        c.setBlocked(true);
        assertThat(c.accountStatus()).isEqualTo("BLOCKED");
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "Portowa 1, 70-001, Szczecin, 'Portowa 1, 70-001 Szczecin'",
            "Portowa 1, null, Szczecin, 'Portowa 1, Szczecin'",
            "null, 70-001, Szczecin, '70-001 Szczecin'",
            "' ', ' ', Szczecin, 'Szczecin'",
            "Portowa 1, 70-001, null, 'Portowa 1'",
            "Portowa 1, 70-001, ' ', 'Portowa 1'",
            "null, null, null, ''"})
    void displayAddressSkipsBlankParts(String street, String postal, String city, String expected) {
        Company c = new Company();
        c.setStreet(street);
        c.setPostalCode(postal);
        c.setCity(city);
        assertThat(c.displayAddress()).isEqualTo(expected);
    }

    @Test
    void displayShortNameFallsBackToTheName() {
        Company c = new Company();
        c.setName("Agro-Pol sp. z o.o.");
        assertThat(c.displayShortName()).isEqualTo("Agro-Pol sp. z o.o.");
        c.setShortName(" ");
        assertThat(c.displayShortName()).isEqualTo("Agro-Pol sp. z o.o.");
        c.setShortName("Agro-Pol");
        assertThat(c.displayShortName()).isEqualTo("Agro-Pol");
    }

    @ParameterizedTest
    @EnumSource(VerificationCase.Status.class)
    void verificationCaseIsOpenOnlyWhileAwaitingADecision(VerificationCase.Status status) {
        VerificationCase vc = new VerificationCase();
        vc.setStatus(status);
        boolean open = status == VerificationCase.Status.PENDING || status == VerificationCase.Status.NEEDS_INFO
                || status == VerificationCase.Status.REVERIFICATION_DUE;
        assertThat(vc.isOpen()).isEqualTo(open);
    }

    @Test
    void checksRunningOnlyForTheRunningMarker() {
        VerificationCase vc = new VerificationCase();
        assertThat(vc.checksRunning()).isFalse();
        vc.setChecksStatus("RUNNING");
        assertThat(vc.checksRunning()).isTrue();
        vc.setChecksStatus("DONE");
        assertThat(vc.checksRunning()).isFalse();
        assertThat(vc.getKybTier()).isEqualTo(RiskTier.LOW);
    }

    @Test
    void fullNameIsSplitOnTheFirstSpaceAndJoinedTrimmed() {
        AppUser u = new AppUser();
        assertThat(u.fullName()).isEmpty();
        u.setFullName("  Anna Maria Nowak ");
        assertThat(u.getFirstName()).isEqualTo("Anna");
        assertThat(u.getLastName()).isEqualTo("Maria Nowak");
        assertThat(u.fullName()).isEqualTo("Anna Maria Nowak");
        u.setFullName("Anna");
        assertThat(u.getLastName()).isEmpty();
        assertThat(u.fullName()).isEqualTo("Anna");
        u.setFullName(null);
        assertThat(u.fullName()).isEmpty();
        assertThat(u.getStatus()).isEqualTo(AppUser.ACTIVE);
    }

    @Test
    void entitiesHaveTheirDefaults() {
        assertThat(new CompanyLocation().getCountry()).isEqualTo("PL");
        assertThat(new AuditEntry()).isNotNull();
        assertThat(new KybEvent()).isNotNull();
        assertThat(new KybMonitoringCheck()).isNotNull();
        assertThat(new CompanyDocument()).isNotNull();
    }

    @Test
    void effective_withoutMarket_dropsBuyAndSell_keepsPlatformAndCarry() {
        Company c = new Company();
        c.setStatus(KybStatus.VERIFIED);
        c.setCapabilities(new LinkedHashSet<>(List.of("BUY", "SELL", "PLATFORM", "CARRY")));

        assertThat(CompanyCapabilities.effective(c, false, false)).containsExactly("PLATFORM", "CARRY");
        assertThat(CompanyCapabilities.effective(c, true, false)).containsExactly("BUY", "SELL", "PLATFORM", "CARRY");
    }

    @Test
    void warehouseRoles_allowedForCompanyWithoutCapabilities() {
        assertThat(Role.WAREHOUSE_SUPERVISOR.allowedFor(Set.of())).isTrue();
        assertThat(Role.WAREHOUSE_OPERATOR.allowedFor(Set.of())).isTrue();
        assertThat(Role.SALES_MANAGER.allowedFor(Set.of())).isFalse();
    }
}
