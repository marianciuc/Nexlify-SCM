package com.marianciuc.nexifly.analytics.web;

import com.marianciuc.nexifly.analytics.profit.ProfitAnalyticsService;
import com.marianciuc.nexifly.analytics.service.BuyerAnalyticsService;
import com.marianciuc.nexifly.analytics.service.PlatformAnalyticsService;
import com.marianciuc.nexifly.analytics.service.SellerAnalyticsService;
import com.marianciuc.nexifly.commons.context.TenantContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Analytics read API (note 13 §5). Company views are always scoped to the caller's tenant (JWT claim {@code company_id});
 * platform views are aggregates only. Roles per note 03 §5.1.
 */
@RestController
@RequestMapping("/api/v1/analytics")
public class AnalyticsController {

    static final String BUYER_ROLES = "hasAnyRole('COMPANY_ADMIN','PURCHASER','COMPANY_FINANCE')";
    static final String SELLER_ROLES = "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER','WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','COMPANY_FINANCE')";
    /** Profit carries cost data (💰): no WAREHOUSE_OPERATOR. */
    static final String PROFIT_ROLES = "hasAnyRole('COMPANY_ADMIN','SALES_MANAGER','WAREHOUSE_SUPERVISOR','COMPANY_FINANCE')";
    static final String PLATFORM_ROLES = "hasAnyRole('PLATFORM_ADMIN','PLATFORM_MODERATOR','FINANCE_OFFICER','LOGISTICS_PLANNER','LOGISTICS_OPERATOR')";
    /** KPI tiles and the two charts of the shared platform dashboard (SCR-700: ADM VER CAT MOD FIN). */
    static final String PLATFORM_DASHBOARD_ROLES = "hasAnyRole('PLATFORM_ADMIN','PLATFORM_MODERATOR','FINANCE_OFFICER',"
            + "'LOGISTICS_PLANNER','LOGISTICS_OPERATOR','VERIFICATION_OFFICER','CATALOG_MODERATOR')";

    private final BuyerAnalyticsService buyer;
    private final SellerAnalyticsService seller;
    private final PlatformAnalyticsService platform;
    private final ProfitAnalyticsService profit;

    public AnalyticsController(BuyerAnalyticsService buyer, SellerAnalyticsService seller, PlatformAnalyticsService platform,
                               ProfitAnalyticsService profit) {
        this.buyer = buyer;
        this.seller = seller;
        this.platform = platform;
        this.profit = profit;
    }

    // ------------------------------------------------------------------------------------------- buyer

    @GetMapping("/buyer")
    @PreAuthorize(BUYER_ROLES)
    public Dto.BuyerDashboardAnalytics buyer(@RequestParam(defaultValue = "30") String period) {
        return buyer.dashboard(TenantContext.requireCompanyId(), period);
    }

    // ------------------------------------------------------------------------------------------- seller

    @GetMapping("/seller/profit")
    @PreAuthorize(PROFIT_ROLES)
    public Dto.ProfitReport profit(@RequestParam(defaultValue = "30d") String period) {
        return profit.sellerReport(TenantContext.requireCompanyId(), period); // from the profit marts (BL-52)
    }

    @GetMapping("/seller/abc-xyz")
    @PreAuthorize(SELLER_ROLES)
    public Dto.AbcXyzReport abcXyz() {
        return seller.abcXyz(TenantContext.requireCompanyId());
    }

    @GetMapping("/seller/scorecard")
    @PreAuthorize(SELLER_ROLES)
    public Dto.SellerScorecard scorecard() {
        return seller.scorecard(TenantContext.requireCompanyId());
    }

    @GetMapping("/seller/sales")
    @PreAuthorize(SELLER_ROLES)
    public List<Dto.SalesTrendPoint> sales(@RequestParam(defaultValue = "6") int months) {
        return seller.sales(TenantContext.requireCompanyId(), months);
    }

    // ------------------------------------------------------------------------------------------- platform

    @GetMapping("/platform/kpis")
    @PreAuthorize(PLATFORM_DASHBOARD_ROLES)
    public Dto.PlatformKpis kpis(@RequestParam(required = false) String period) {
        return platform.kpis(period);
    }

    @GetMapping("/platform/gmv-outcome")
    @PreAuthorize(PLATFORM_ROLES)
    public List<Dto.GmvOutcomePoint> gmvOutcome() {
        return platform.gmvOutcome();
    }

    @GetMapping("/platform/category-shares")
    @PreAuthorize(PLATFORM_ROLES)
    public Dto.CategoryShares categoryShares(@RequestParam(required = false) String period) {
        return platform.categoryShares(period);
    }

    @GetMapping("/platform/seller-scores")
    @PreAuthorize(PLATFORM_ROLES)
    public List<Dto.SellerScoreRow> sellerScores() {
        return platform.sellerScores();
    }

    @GetMapping("/platform/gmv-trend")
    @PreAuthorize(PLATFORM_DASHBOARD_ROLES)
    public List<Dto.GmvTrendPoint> gmvTrend() {
        return platform.gmvTrend();
    }

    @GetMapping("/platform/new-companies")
    @PreAuthorize(PLATFORM_DASHBOARD_ROLES)
    public List<Dto.NewCompaniesPoint> newCompanies() {
        return platform.newCompanies();
    }
}
