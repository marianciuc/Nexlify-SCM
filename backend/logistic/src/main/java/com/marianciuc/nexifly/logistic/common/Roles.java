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
    /**
     * Driver app: the platform {@code DRIVER} and the partner {@code FLEET_DRIVER}; the profile is bound by user id
     * ({@code DriverBinding}, {@code CarrierScopeResolver#forDriver}), never by the role alone.
     */
    public static final String DRIVER = "hasAnyRole('DRIVER','FLEET_DRIVER')";
    /** Driver roles that may read {@code GET /scope} (the same set as {@link #DRIVER}). */
    public static final String SCOPE_DRIVER = "hasAnyRole('DRIVER','FLEET_DRIVER')";
    /** Seller warehouse staff (dock slots, readiness). */
    public static final String WAREHOUSE =
            "hasAnyRole('WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','COMPANY_ADMIN','SALES_MANAGER')";

    /** Seller staff who may send parcels by courier (WS-7); the module and the company are checked by the service. */
    public static final String COURIER =
            "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER','WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','FLEET_MANAGER')";
}
