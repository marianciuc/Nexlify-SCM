package com.marianciuc.nexifly.inventory.common;

import java.util.Set;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;

/**
 * Who may see 💰 fields (unit/landed cost, COGS, margin, stock valuation) — vault note 03 §5.1 rows
 * "Остатки и партии: просмотр" and "Прибыль продавца, стоимость запаса": COMPANY_ADMIN, SALES_MANAGER,
 * WAREHOUSE_SUPERVISOR, COMPANY_FINANCE (own company). No platform role gets them (T-SEC-07: PLATFORM_ADMIN does
 * not), WAREHOUSE_OPERATOR and buyers do not. SYSTEM_INTERNAL is service-to-service (orders checkout).
 */
public final class CostVisibility {

    public static final Set<String> COST_ROLES =
            Set.of("COMPANY_ADMIN", "SALES_MANAGER", "WAREHOUSE_SUPERVISOR", "COMPANY_FINANCE", "SYSTEM_INTERNAL");

    private CostVisibility() {
    }

    public static boolean canSeeCost() {
        return TenantContext.current().map(CurrentUser::roles)
                .map(roles -> roles.stream().anyMatch(COST_ROLES::contains)).orElse(false);
    }
}
