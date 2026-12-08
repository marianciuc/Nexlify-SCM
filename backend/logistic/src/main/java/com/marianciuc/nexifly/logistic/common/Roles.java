package com.marianciuc.nexifly.logistic.common;

/** SpEL fragments for {@code @PreAuthorize} (roles from vault note 03 §5.1). */
public final class Roles {

    private Roles() {
    }

    /** Planner workspace: planning runs, trips, fleet catalogue, docks, reports. */
    public static final String LOGISTICS =
            "hasAnyRole('LOGISTICS_PLANNER','LOGISTICS_OPERATOR','HUB_OPERATOR','PLATFORM_ADMIN')";
    /**
     * Fleet workspace shared by the platform carrier and partner fleets: the caller is then resolved to a carrier scope
     * ({@code CarrierScopeResolver}); platform-only operations add {@code scope.requirePlatform()}.
     */
    public static final String FLEET =
            "hasAnyRole('LOGISTICS_PLANNER','LOGISTICS_OPERATOR','HUB_OPERATOR','PLATFORM_ADMIN','FLEET_MANAGER','COMPANY_ADMIN')";
    // Task 8 adds FLEET_DRIVER together with user_id binding (DriverService.currentDriver binds by e-mail until then).
    public static final String DRIVER = "hasRole('DRIVER')";
    /** Driver roles that may only read {@code GET /scope}. */
    public static final String SCOPE_DRIVER = "hasAnyRole('DRIVER','FLEET_DRIVER')";
    /** Seller warehouse staff (dock slots, readiness). */
    public static final String WAREHOUSE =
            "hasAnyRole('WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','COMPANY_ADMIN','SALES_MANAGER')";
}
