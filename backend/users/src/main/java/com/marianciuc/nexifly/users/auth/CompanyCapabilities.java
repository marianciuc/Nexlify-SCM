package com.marianciuc.nexifly.users.auth;

import java.util.List;

import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybStatus;

/** Capabilities a company's users carry (session and JWT claim): only while verified and not blocked (vault 46). */
public final class CompanyCapabilities {

    private CompanyCapabilities() {
    }

    public static List<String> effective(Company company) {
        return company != null && !company.isBlocked()
                && (company.getStatus() == KybStatus.VERIFIED || company.getStatus() == KybStatus.REVERIFICATION_DUE)
                ? List.copyOf(company.getCapabilities()) : List.of();
    }
}
