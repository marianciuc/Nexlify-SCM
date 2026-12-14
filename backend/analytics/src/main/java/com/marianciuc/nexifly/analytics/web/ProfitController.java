package com.marianciuc.nexifly.analytics.web;

import com.marianciuc.nexifly.analytics.profit.ProfitAnalyticsService;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Profit marts API (note 35 §9, BL-52). Cost and profit are visible only to the seller's finance roles and to
 * platform finance (§12, T-PRC-07): a foreign seller gets 404, never the numbers.
 */
@RestController
@RequestMapping("/api/v1/analytics/profit")
public class ProfitController {

    static final String PLATFORM_FINANCE_ROLES = "hasAnyRole('FINANCE_OFFICER','PLATFORM_ADMIN')";
    static final String ORDER_ROLES = "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER','WAREHOUSE_SUPERVISOR','COMPANY_FINANCE',"
            + "'FINANCE_OFFICER','PLATFORM_ADMIN')";

    private final ProfitAnalyticsService profit;

    public ProfitController(ProfitAnalyticsService profit) {
        this.profit = profit;
    }

    @GetMapping("/orders/{orderId}")
    @PreAuthorize(ORDER_ROLES)
    public Dto.OrderProfit order(@PathVariable UUID orderId) {
        CurrentUser user = TenantContext.require();
        boolean platform = user.hasRole("FINANCE_OFFICER") || user.hasRole("PLATFORM_ADMIN");
        return profit.order(orderId, user.companyId(), platform);
    }

    @GetMapping("/seller")
    @PreAuthorize(AnalyticsController.PROFIT_ROLES)
    public Dto.SellerProfitBreakdown seller(@RequestParam(required = false) String from,
                                            @RequestParam(required = false) String to,
                                            @RequestParam(defaultValue = "offer") String groupBy) {
        return profit.sellerBreakdown(TenantContext.requireCompanyId(), from, to, groupBy);
    }

    @GetMapping("/platform")
    @PreAuthorize(PLATFORM_FINANCE_ROLES)
    public Dto.PlatformRevenueReport platform(@RequestParam(required = false) String from,
                                              @RequestParam(required = false) String to) {
        return profit.platform(from, to);
    }
}
