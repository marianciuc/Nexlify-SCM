package com.marianciuc.nexifly.users.auth;

import java.util.List;

import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybStatus;

/** Capabilities a company's users carry (session and JWT claim): only while verified and not blocked (vault 46). */
public final class CompanyCapabilities {

    private CompanyCapabilities() {
    }

    /** BUY and SELL belong to the MARKET module: without it they are dropped (PLATFORM and CARRY stay). */
    public static List<String> effective(Company company, boolean marketEnabled) {
        if (company == null || company.isBlocked()
                || (company.getStatus() != KybStatus.VERIFIED && company.getStatus() != KybStatus.REVERIFICATION_DUE)) {
            return List.of();
        }
        return company.getCapabilities().stream()
                .filter(c -> marketEnabled || !(c.equals("BUY") || c.equals("SELL")))
                .toList();
    }
}
