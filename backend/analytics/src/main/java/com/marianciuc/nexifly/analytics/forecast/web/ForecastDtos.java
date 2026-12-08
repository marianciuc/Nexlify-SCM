package com.marianciuc.nexifly.analytics.forecast.web;

import java.util.List;
import java.util.Map;

/**
 * API records of the forecast (spec §7; plan decision 11: plain public records, the frontend honesty test parses them).
 * Quantities are numbers, money strings, instants ISO-8601 strings, dates {@code yyyy-MM-dd}.
 */
public final class ForecastDtos {

    private ForecastDtos() {
    }

    /** One forecast run; {@code finishedAt}/{@code error} null while RUNNING, {@code error} only on FAILED. */
    public record RunView(String id, String trigger, String status, String startedAt, String finishedAt,
                          String asOfWeek, int products, String requestedByEmail, String error) {
    }

    /** Company settings (spec §5.12); {@code serviceLevel} as text with 3 decimals ("0.950"); version 0 = defaults. */
    public record SettingsView(String serviceLevel, int reviewWeeks, int overstockWeeks, int deadStockDays,
                               int defaultLeadTimeDays, long version, String updatedAt, String updatedByEmail) {
    }

    public record SettingsInput(String serviceLevel, Integer reviewWeeks, Integer overstockWeeks,
                                Integer deadStockDays, Integer defaultLeadTimeDays, Long version) {
    }

    /** Settings saved; {@code run} null and {@code runDeferred} true when the 10-minute limit blocked the run. */
    public record SettingsSaved(SettingsView settings, RunView run, boolean runDeferred, String nextAllowedAt) {
    }

    /** {@code leadTimeDays} null clears the override; {@code excluded} null = false. */
    public record ProductSettingsInput(Integer leadTimeDays, Boolean excluded, String note, Long version) {
    }

    public record ProductSettingsView(String productId, Integer leadTimeDays, boolean excluded, String note,
                                      long version, String updatedAt, String updatedByEmail) {
    }

    /** Product settings saved; {@code item} is the product recalculated by the PRODUCT run (null if it has no result). */
    public record ProductSettingsSaved(ProductSettingsView settings, ReplenishmentItem item) {
    }

    public record SupplierRef(String id, String name) {
    }

    /**
     * Result of the latest full run, the settings it ran with, the number of products per status (every status key,
     * whatever the filter) and the filtered items; {@code run} null and {@code items} empty before the first OK run.
     */
    public record ReplenishmentList(RunView run, SettingsView settings, Map<String, Integer> counts,
                                    List<ReplenishmentItem> items) {
    }

    /**
     * One product. Quantities are numbers, {@code excessValue} money text, percentages fractions. An undefined number
     * is null: {@code wape} null comes with {@code wapeReason}, {@code coverWeeks} null means no demand. {@code
     * wapeQuality} GOOD (at most 0.20), MODERATE (at most 0.50) or LOW.
     */
    public record ReplenishmentItem(String productId, String sku, String name, String unit, String status,
                                    String demandClass, String method, Double velocity4w, Double velocity13w,
                                    Double forecastWeekly, Double wape, String wapeReason, String wapeQuality,
                                    Double leadTimeDays, String leadTimeSource, Double safetyStock,
                                    Integer reorderPoint, Integer currentRopTotal, Integer available,
                                    Integer onOrder, Integer suggestedQty, Double coverWeeks, Integer excessQty,
                                    String excessValue, String purchaseVerdict, Integer purchased26w,
                                    Integer sold26w, SupplierRef supplier, String warehouseId) {
    }

    /** The product screen: its item plus everything behind the numbers (spec §7.1). */
    public record ReplenishmentDetail(ReplenishmentItem item, String runId, List<HistoryWeek> history,
                                      List<ForecastPointView> forecast, List<BacktestPointView> backtest,
                                      List<CandidateView> candidates, Double baselineWape, SeasonalityView seasonality,
                                      LeadTimeView leadTime, CalculationView calculation, List<LevelView> levels,
                                      List<RunHistoryRow> runs, ProductSettingsView productSettings) {
    }

    public record HistoryWeek(String week, double direct, double market) {
    }

    public record ForecastPointView(String week, double value, double lo80, double hi80) {
    }

    public record BacktestPointView(String week, double actual, double forecast) {
    }

    /** {@code reason} explains an undefined {@code wape}, {@code maseReason} an undefined {@code mase}. */
    public record CandidateView(String method, Double alpha, Double wape, Double bias, Double mase, Double sigmaE,
                                String reason, String maseReason) {
    }

    /** {@code indices} empty and {@code reason} SHORT_HISTORY below 104 weeks; a month without weeks is null. */
    public record SeasonalityView(List<Double> indices, String strength, String reason, List<SeasonYear> years) {
    }

    public record SeasonYear(int year, List<Double> months) {
    }

    public record LeadTimeView(Double days, Double sdDays, String source, List<LeadTimeObservationView> observations) {
    }

    public record LeadTimeObservationView(String purchaseOrderNumber, String supplierName, String sentOn,
                                          String firstReceiptOn, String documentNumber, int days) {
    }

    /** The reorder point formula with its numbers (spec §5.9); null on the detail when the product has no plan. */
    public record CalculationView(double z, String serviceLevel, double leadTimeWeeks, Double sigmaE,
                                  String sigmaESource, double d, double sigmaLWeeks, double dlt, double safetyStock,
                                  int reorderPoint, int reviewWeeks, int orderUpTo, int position) {
    }

    /** A warehouse's stock level of the product, read live from inventory. */
    public record LevelView(String warehouseId, String code, Integer reorderPoint, Integer maxLevel,
                            Integer reorderQty) {
    }

    public record RunHistoryRow(String runId, String finishedAt, String trigger, String requestedByEmail,
                                String method, Double forecastWeekly, Integer reorderPoint, Double wape) {
    }

    public record AuditView(String id, String at, String actorEmail, String action, String productId,
                            Map<String, Object> details) {
    }

    // ------------------------------------------------------------------------------------------------ every plan (spec §7.3)

    /** One of the five stock age buckets D0_30 … D365_PLUS; money is a cost field (net). */
    public record AgeBucketView(String bucket, int qty, String valueNet) {
    }

    public record StockHealthTotals(int available, String valueNet, int deadCount, String deadValueNet) {
    }

    /** {@code trend} and {@code coverWeeks} null = undefined (no 13-week demand); {@code lastSaleAt} null = never sold. */
    public record StockHealthItem(String productId, String sku, String name, int available, String valueNet,
                                  List<AgeBucketView> ageing, double velocity4w, double velocity13w,
                                  double velocity52w, Double trend, String lastSaleAt, Integer daysWithoutSale,
                                  Double coverWeeks, String status) {
    }

    public record StockHealthView(String asOf, int deadStockDays, List<AgeBucketView> ageing,
                                  StockHealthTotals totals, List<StockHealthItem> items) {
    }

    /** Sales of one product over complete weeks; {@code revenueNet} money text over the same weeks. */
    public record ProductSales(String productId, List<HistoryWeek> weeks, double velocity4w, double velocity13w,
                               double velocity52w, Double trend, String lastSaleAt, String revenueNet) {
    }

    /** Unit prices at 4 decimals text, {@code changePct} a fraction (last receipt against the previous one). */
    public record PriceRow(String productId, String sku, String name, String lastPrice, SupplierRef lastSupplier,
                           String avgPrice, String prevAvgPrice, Double changePct, String minPrice, String maxPrice,
                           int receipts) {
    }

    public record SpendRow(String month, String supplierId, String supplierName, String amountNet) {
    }

    public record PurchasePriceList(String from, String to, List<PriceRow> items, List<SpendRow> spendByMonth,
                                    List<PriceRow> topIncreases) {
    }

    public record ReceiptRow(String postedAt, String documentNumber, String purchaseOrderNumber, String supplierName,
                             int quantity, String unitPrice, String amountNet, Integer leadTimeDays) {
    }

    public record SupplierPriceRow(String supplierId, String name, String avgPrice, String lastPrice, int receipts,
                                   Double avgLeadTimeDays) {
    }

    public record ProductPrices(List<ReceiptRow> receipts, List<SupplierPriceRow> suppliers,
                                String cheapestSupplierId) {
    }

    /**
     * {@code channel} DIRECT, MARKET or ALL. {@code costedRevenueNet} is the revenue of the lines that have a cost:
     * {@code marginNet = costedRevenueNet - costNet}, {@code marginPct = marginNet / costedRevenueNet} (null when it
     * is 0); it equals {@code revenueNet} when {@code linesWithoutCost} is 0.
     */
    public record CostRow(String productId, String sku, String name, String channel, int soldQty, String revenueNet,
                          String costedRevenueNet, String costNet, String marginNet, Double marginPct, int linesWithoutCost) {
    }

    public record CostsView(String from, String to, List<CostRow> items) {
    }
}
