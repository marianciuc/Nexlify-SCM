package com.marianciuc.nexifly.analytics.forecast.web;

import java.util.Set;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;

/** Who may use the forecast (spec §5.16): the warehouse operator sees nothing; the plan gate comes on top. */
public final class ForecastRoles {

    /** Owner, warehouse supervisor, sales manager, company finance, purchaser. */
    public static final String READ =
            "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','SALES_MANAGER','COMPANY_FINANCE','PURCHASER')";
    /** Owner, warehouse supervisor, purchaser. */
    public static final String MANAGE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','PURCHASER')";
    /** Costs and margins (💰, vault 03 §5.1, as inventory's CostVisibility and the profit report): no PURCHASER. */
    public static final String COST_READ =
            "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','SALES_MANAGER','COMPANY_FINANCE')";

    private static final Set<String> COST_ROLES =
            Set.of("COMPANY_ADMIN", "WAREHOUSE_SUPERVISOR", "SALES_MANAGER", "COMPANY_FINANCE");

    private ForecastRoles() {
    }

    /** True when the caller holds a role that may see stock and cost values; the screens null them otherwise. */
    public static boolean canSeeCost() {
        return TenantContext.current().map(CurrentUser::roles)
                .map(roles -> roles.stream().anyMatch(COST_ROLES::contains)).orElse(false);
    }
}
