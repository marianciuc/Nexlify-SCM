package com.marianciuc.nexifly.analytics.forecast.web;

/** Who may use the forecast (spec §5.16): the warehouse operator sees nothing; the plan gate comes on top. */
public final class ForecastRoles {

    /** Owner, warehouse supervisor, sales manager, company finance, purchaser. */
    public static final String READ =
            "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','SALES_MANAGER','COMPANY_FINANCE','PURCHASER')";
    /** Owner, warehouse supervisor, purchaser. */
    public static final String MANAGE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','PURCHASER')";

    private ForecastRoles() {
    }
}
