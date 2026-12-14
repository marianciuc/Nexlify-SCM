package com.marianciuc.nexifly.billing.direct;

/** {@code @PreAuthorize} expressions of direct invoices (spec §4.9). */
public final class DirectInvoiceRoles {

    /** Issue, cancel and correct. */
    public static final String ISSUE = "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER','COMPANY_FINANCE')";
    /** Read: the issuers plus the warehouse supervisor (no buttons). */
    public static final String READ = "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER','COMPANY_FINANCE','WAREHOUSE_SUPERVISOR')";
    /** KSeF credentials and switch. */
    public static final String KSEF_ADMIN = "hasRole('COMPANY_ADMIN')";
    /** Invoice settings (exemption basis, defaults). */
    public static final String SETTINGS_WRITE = "hasAnyRole('COMPANY_ADMIN','COMPANY_FINANCE')";

    /** Role names behind {@link #READ}. */
    static final java.util.Set<String> READ_ROLES = java.util.Set.of("COMPANY_ADMIN", "SALES_MANAGER", "COMPANY_FINANCE",
            "WAREHOUSE_SUPERVISOR");

    /** Role names behind {@link #ISSUE}, for the {@code actions} of a view. */
    static final java.util.Set<String> ISSUER_ROLES = java.util.Set.of("COMPANY_ADMIN", "SALES_MANAGER", "COMPANY_FINANCE");

    private DirectInvoiceRoles() {
    }
}
