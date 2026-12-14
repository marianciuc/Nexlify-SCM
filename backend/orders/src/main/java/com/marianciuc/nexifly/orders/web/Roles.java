package com.marianciuc.nexifly.orders.web;

/** {@code @PreAuthorize} expressions (vault note 03 §5.1). */
public final class Roles {
    public static final String BUYER = "hasAnyRole('PURCHASER','COMPANY_ADMIN')";
    public static final String SELLER = "hasAnyRole('SALES_MANAGER','COMPANY_ADMIN','WAREHOUSE_SUPERVISOR')";
    public static final String BUYER_OR_SELLER = "hasAnyRole('PURCHASER','COMPANY_ADMIN','SALES_MANAGER','WAREHOUSE_SUPERVISOR')";
    public static final String MODERATOR = "hasRole('PLATFORM_MODERATOR')";
    /** Queue reads; PLATFORM_ADMIN sees them on the admin overview (read-only, decisions stay with the moderator). */
    public static final String DISPUTE_READER = "hasAnyRole('PLATFORM_MODERATOR','FINANCE_OFFICER','PLATFORM_ADMIN')";
    public static final String RISK_REVIEWER = "hasAnyRole('FINANCE_OFFICER','PLATFORM_MODERATOR')";
    /** Read-only risk queue (admin overview); approve/reject keep {@link #RISK_REVIEWER}. */
    public static final String RISK_READER = "hasAnyRole('FINANCE_OFFICER','PLATFORM_MODERATOR','PLATFORM_ADMIN')";

    /** ERP imports by the integration service (system identity + X-Acting-Company-Id, note 08 §8). */
    public static final String SYSTEM_IMPORT = "hasRole('SYSTEM_INTERNAL')";
    /** Service-to-service reads (system identity only). */
    public static final String SYSTEM_INTERNAL = "hasRole('SYSTEM_INTERNAL')";

    private Roles() {
    }
}
