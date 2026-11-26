package com.marianciuc.nexifly.logistic.common;

/** SpEL fragments for {@code @PreAuthorize} (roles from vault note 03 §5.1). */
public final class Roles {

    private Roles() {
    }

    /** Planner workspace: planning runs, trips, fleet catalogue, docks, reports. */
    public static final String LOGISTICS =
            "hasAnyRole('LOGISTICS_PLANNER','LOGISTICS_OPERATOR','HUB_OPERATOR','PLATFORM_ADMIN')";
    public static final String DRIVER = "hasRole('DRIVER')";
    /** Seller warehouse staff (dock slots, readiness). */
    public static final String WAREHOUSE =
            "hasAnyRole('WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','COMPANY_ADMIN','SALES_MANAGER')";
}
