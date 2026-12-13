package com.marianciuc.nexifly.users.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashSet;
import java.util.List;

import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybStatus;
import org.junit.jupiter.api.Test;

/** WS-6: CARRY of a company is derived from the TRANSPORT module, like BUY/SELL from MARKET. */
class CompanyCapabilitiesTest {

    private static Company company(KybStatus status, String... caps) {
        Company c = new Company();
        c.setStatus(status);
        c.setCapabilities(new LinkedHashSet<>(List.of(caps)));
        return c;
    }

    @Test
    void fourModuleCombinations() {
        Company c = company(KybStatus.VERIFIED, "BUY", "SELL");
        assertThat(CompanyCapabilities.effective(c, false, false)).isEmpty();
        assertThat(CompanyCapabilities.effective(c, true, false)).containsExactly("BUY", "SELL");
        assertThat(CompanyCapabilities.effective(c, false, true)).containsExactly("CARRY");
        assertThat(CompanyCapabilities.effective(c, true, true)).containsExactly("BUY", "SELL", "CARRY");
    }

    @Test
    void unverifiedCompanyGetsNothingEvenWithTransport() {
        assertThat(CompanyCapabilities.effective(company(KybStatus.PENDING, "BUY"), true, true)).isEmpty();
        assertThat(CompanyCapabilities.effective(null, true, true)).isEmpty();
    }

    @Test
    void platformKeepsStoredCarry() {
        Company platform = company(KybStatus.VERIFIED, "PLATFORM", "CARRY");
        assertThat(CompanyCapabilities.effective(platform, false, false)).containsExactly("PLATFORM", "CARRY");
        assertThat(CompanyCapabilities.effective(platform, false, true)).containsExactly("PLATFORM", "CARRY");
    }

    @Test
    void carryNeverPersisted() {
        Company c = company(KybStatus.VERIFIED, "BUY");
        CompanyCapabilities.effective(c, true, true);
        assertThat(c.getCapabilities()).containsExactly("BUY");
    }
}
