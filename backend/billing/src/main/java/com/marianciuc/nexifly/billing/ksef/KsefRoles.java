package com.marianciuc.nexifly.billing.ksef;

/** {@code @PreAuthorize} expressions of the KSeF settings. */
public final class KsefRoles {

    /** Switch and credentials: the company admin only. */
    public static final String KSEF_ADMIN = "hasRole('COMPANY_ADMIN')";
    /** Reading the settings: the roles that may edit invoice settings. */
    public static final String SETTINGS_READ = "hasAnyRole('COMPANY_ADMIN','COMPANY_FINANCE')";

    private KsefRoles() {
    }
}
