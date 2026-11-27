package com.marianciuc.nexifly.analytics.web;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** Response shapes, field-for-field with the frontend TS types (money = 2-dp decimal strings). */
public final class Dto {

    private Dto() {
    }

    // ---------------------------------------------------------------- orders/buyer-docs-types.ts

    public record SavingsByOrder(String orderId, String orderNumber, String sellerName, String savings) {
    }

    public record FastestSeller(String name, double days) {
    }

    public record MonthValue(String month, double value) {
    }

    public record BuyerDashboardAnalytics(String period, boolean empty, String savings, Double savingsDeltaPct,
                                          List<SavingsByOrder> savingsByOrder, Double otifPct, int otifOnTime,
                                          int otifTotal, Double leadTimeDays, FastestSeller fastestSeller,
                                          List<String> noDataSellers, List<MonthValue> months) {
    }

    // ---------------------------------------------------------------- analytics/seller-types.ts

    public record ProfitRow(String key, String productName, String batch, double quantity, String unit,
                            String revenue, String unitCost, String cogs, String commission, String profit,
                            boolean adjusted) {
    }

    public record OrderProfit(String revenue, String cogs, String commission, String profit, double marginPct,
                              Double marginBeforeAdjustmentPct, List<ProfitRow> rows, double quantity) {
    }

    public record ProfitOrderRow(String orderId, String number, String buyer, String placedAt, OrderProfit profit) {
    }

    public record ProfitTrendPoint(String label, double current, double previous) {
    }

    public record ProfitReport(String period, String revenue, String cogs, String commission, String profit,
                               double marginPct, double revenueDeltaPct, double profitDeltaPct, double marginDeltaPp,
                               double commissionPct, List<ProfitTrendPoint> trend, List<ProfitOrderRow> orders) {
    }

    public record AbcProduct(String offerId, String productName, String abc, String xyz, String revenue90d,
                             double cvPct) {
    }

    public record AbcXyzReport(int historyDays, List<AbcProduct> products) {
    }

    public record ScoreComponent(String id, double valuePct, double weightPct, double score, int count, int total,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) Integer accepted) {
    }

    public record SellerScorecard(Double score, int ordersInWindow, int windowDays, List<ScoreComponent> components,
                                  List<ProfitTrendPoint> history) {
    }

    public record SalesTrendPoint(String label, double net) {
    }

    // ---------------------------------------------------------------- profit marts (note 35 §8-§9, BL-52)

    /** One group of {@code GET /analytics/profit/seller?groupBy=offer|category|buyer}. */
    public record ProfitGroupRow(String key, String label, int orders, double quantity, String revenue, String cogs,
                                 String commission, String profit, double grossMarginPct, double marginPct) {
    }

    /**
     * Seller profit KPIs (note 35 §8): gross margin Σ(goods − COGS)/Σ goods, profit Σ(goods − COGS − commission),
     * share of lines below the warn margin (10 %, §3.2) and the COGS estimate error avg |actual − estimate| / actual.
     */
    public record SellerProfitBreakdown(String from, String to, String groupBy, int orders, int lines,
                                        int linesWithActualCogs, String revenue, String cogs, String cogsAdjustment,
                                        String commission, String profit, double grossMarginPct, double marginPct,
                                        Double belowWarnMarginSharePct, Double cogsEstimateErrorPct,
                                        List<ProfitGroupRow> rows) {
    }

    /** Same shape as {@code finance/types.ts:PlatformFinanceMonth}. */
    public record PlatformRevenueMonth(String month, double commission, double logisticsMargin, double other) {
    }

    /**
     * Platform revenue (note 35 §8): commission + logistics margin (P_delivery − C_alloc, only for orders whose
     * shipments are planned), take rate = revenue / GMV (goods + delivery). {@code closed*} = completed orders only.
     */
    public record PlatformRevenueReport(String from, String to, int orders, int ordersWithDeliveryCost,
                                        int completedOrders, String goodsNet, String deliveryNet, String gmv,
                                        String commission, String deliveryNetPlanned, String deliveryAllocCost,
                                        String logisticsMargin, Double logisticsMarginPct, String revenue,
                                        double takeRatePct, String closedGmv, String closedRevenue,
                                        Double closedTakeRatePct, List<PlatformRevenueMonth> months) {
    }

    // ---------------------------------------------------------------- platform/admin-ops-types.ts

    public record PlatformKpis(String period, String buyerSavings, Double savingsVsSoloPct, Double fillRate,
                               Double fillDeltaPp, Double otif, Double otifDeltaPp, int deliveries,
                               Double co2AvoidedTonnes, Double kmSaved, String gmv, Double gmvDeltaPct,
                               int activeCompanies, int newCompanies, boolean insufficientData) {
    }

    public record GmvOutcomePoint(String month, double delivered, double inTransit, double undelivered) {
    }

    public record CategoryShare(String key, String label, double share) {
    }

    public record CategoryShares(int items, List<CategoryShare> slices) {
    }

    public record SellerScoreRow(String companyId, String name, Double score, Double otif, Double disputeRate,
                                 int orders90d) {
    }

    public record GmvTrendPoint(String month, double current, double previous) {
    }

    public record NewCompaniesPoint(String month, int count) {
    }

    // ---------------------------------------------------------------- finance/types.ts

    public record ScoreChange(double from, double to) {
    }

    public record CompanyRiskScore(String companyId, String name, String nip, String buyerTier, String kyb,
                                   Double sellerScore, ScoreChange scoreChange, boolean isNew, String updatedAt) {
    }
}
