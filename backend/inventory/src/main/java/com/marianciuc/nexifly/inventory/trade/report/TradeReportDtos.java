package com.marianciuc.nexifly.inventory.trade.report;

import java.math.BigDecimal;
import java.util.List;

/**
 * Sales and purchase report payloads. Cost components ({@code cogsNet}, {@code marginNet}, {@code marginPct}) are
 * {@code null} for a caller without cost visibility and are cut from JSON by the response advices.
 */
public final class TradeReportDtos {

    private TradeReportDtos() {
    }

    /** One group of the sales report: counterparty, product or month. */
    public record SalesReportRow(String key, String label, long quantity, BigDecimal revenueNet, BigDecimal cogsNet,
                                 BigDecimal marginNet, BigDecimal marginPct) {
    }

    /** One group of the purchase report. */
    public record PurchaseReportRow(String key, String label, long quantity, BigDecimal amountNet,
                                    BigDecimal avgNetPrice) {
    }

    /** Sums over the whole filtered set (not the page). */
    public record SalesTotals(long quantity, BigDecimal revenueNet, BigDecimal cogsNet, BigDecimal marginNet,
                              BigDecimal marginPct) {
    }

    public record PurchaseTotals(long quantity, BigDecimal amountNet, BigDecimal avgNetPrice) {
    }

    /** A page of groups plus the totals; the page fields are those of {@code PageResponse}. */
    public record SalesReportPage(List<SalesReportRow> content, int page, int size, long totalElements, int totalPages,
                                  SalesTotals totals) {
    }

    public record PurchaseReportPage(List<PurchaseReportRow> content, int page, int size, long totalElements,
                                     int totalPages, PurchaseTotals totals) {
    }
}
