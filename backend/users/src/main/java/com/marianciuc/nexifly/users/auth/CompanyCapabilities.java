package com.marianciuc.nexifly.users.auth;

import java.util.List;

import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybStatus;

/** Capabilities a company's users carry (session and JWT claim): only while verified and not blocked (vault 46). */
public final class CompanyCapabilities {

    private CompanyCapabilities() {
    }

    /**
     * BUY and SELL belong to the MARKET module: without it they are dropped. CARRY of a company comes from the
     * TRANSPORT module (derived, never stored on the row); a stored CARRY (the platform company) stays regardless.
     */
    public static List<String> effective(Company company, boolean marketEnabled, boolean transportEnabled) {
        if (company == null || company.isBlocked()
                || (company.getStatus() != KybStatus.VERIFIED && company.getStatus() != KybStatus.REVERIFICATION_DUE)) {
            return List.of();
        }
        List<String> out = new java.util.ArrayList<>(company.getCapabilities().stream()
                .filter(c -> marketEnabled || !(c.equals("BUY") || c.equals("SELL")))
                .toList());
        if (transportEnabled && !out.contains("CARRY")) {
            out.add("CARRY");
        }
        return List.copyOf(out);
    }
}
