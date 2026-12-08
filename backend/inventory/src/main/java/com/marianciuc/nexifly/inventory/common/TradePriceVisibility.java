package com.marianciuc.nexifly.inventory.common;

import java.util.Set;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;

/**
 * Who may see trade prices (WS-2 ruling 3): everybody except a caller whose roles contain {@code WAREHOUSE_OPERATOR}
 * and none of the roles that work with prices. {@code CostVisibility} is not touched.
 */
public final class TradePriceVisibility {

    /** Keys of trade prices and sums anywhere in a response. */
    public static final Set<String> TRADE_PRICE_KEYS = Set.of(
            "salePriceNet", "netPrice", "lineNet", "lineVat", "lineGross", "totalNet", "totalVat", "totalGross",
            "discountPct", "priceSource", "unitNetPrice", "revenueNet", "amountNet", "avgNetPrice", "lastNetPrice",
            "turnoverNet12m", "advanceGross");

    private static final Set<String> PRICE_ROLES =
            Set.of("COMPANY_ADMIN", "WAREHOUSE_SUPERVISOR", "SALES_MANAGER", "PURCHASER", "COMPANY_FINANCE");

    private TradePriceVisibility() {
    }

    /**
     * {@code true} when there is no security context. Deliberately unlike {@code CostVisibility.canSeeCost()}, which
     * answers {@code false} then: the endpoints are authenticated, and only a known operator without a price role is cut.
     */
    public static boolean canSeeTradePrice() {
        return TenantContext.current().map(CurrentUser::roles)
                .map(roles -> !roles.contains("WAREHOUSE_OPERATOR") || roles.stream().anyMatch(PRICE_ROLES::contains))
                .orElse(true);
    }
}
