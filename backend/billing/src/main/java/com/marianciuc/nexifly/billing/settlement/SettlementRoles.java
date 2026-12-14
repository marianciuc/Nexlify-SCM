package com.marianciuc.nexifly.billing.settlement;

import java.util.Set;

/** {@code @PreAuthorize} expressions of the settlement module (spec §5.15) and the role names behind them. */
public final class SettlementRoles {

    /** Registers, documents, reports, journal, rozrachunki, PDFs. */
    public static final String READ = "hasAnyRole('COMPANY_ADMIN','COMPANY_FINANCE','SALES_MANAGER','WAREHOUSE_SUPERVISOR')";
    /** KP/KW, other payments, allocations, release, cancel in an open period, dunning letter. */
    public static final String OPERATE = READ;
    /** Create/edit/archive registers, close a cash report, storno. */
    public static final String MANAGE = "hasAnyRole('COMPANY_ADMIN','COMPANY_FINANCE')";
    /** Reopen a cash report. */
    public static final String REOPEN = "hasRole('COMPANY_ADMIN')";
    /** Register, edit, correct and cancel supplier invoices. */
    public static final String PAYABLES = "hasAnyRole('COMPANY_ADMIN','COMPANY_FINANCE','WAREHOUSE_SUPERVISOR','PURCHASER')";
    /** Read supplier invoices (a purchaser sees no register, payment or balance). */
    public static final String PAYABLES_READ =
            "hasAnyRole('COMPANY_ADMIN','COMPANY_FINANCE','SALES_MANAGER','WAREHOUSE_SUPERVISOR','PURCHASER')";
    /** The finance action log. */
    public static final String AUDIT = MANAGE;
    /** Allocations of a direct invoice: the same people who read direct invoices ({@code DirectInvoiceRoles.READ}). */
    public static final String INVOICE_ALLOCATIONS_READ =
            "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER','COMPANY_FINANCE','WAREHOUSE_SUPERVISOR')";

    public static final Set<String> READ_ROLES = Set.of("COMPANY_ADMIN", "COMPANY_FINANCE", "SALES_MANAGER",
            "WAREHOUSE_SUPERVISOR");
    public static final Set<String> OPERATE_ROLES = READ_ROLES;
    public static final Set<String> MANAGE_ROLES = Set.of("COMPANY_ADMIN", "COMPANY_FINANCE");
    public static final Set<String> REOPEN_ROLES = Set.of("COMPANY_ADMIN");
    public static final Set<String> AUDIT_ROLES = MANAGE_ROLES;
    public static final Set<String> PAYABLES_ROLES = Set.of("COMPANY_ADMIN", "COMPANY_FINANCE", "WAREHOUSE_SUPERVISOR",
            "PURCHASER");

    private SettlementRoles() {
    }
}
