package com.marianciuc.nexifly.billing.web.dto;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** {@code frontend/src/api/billing/seller-finance.ts} and {@code frontend/src/api/finance/types.ts}. */
public final class FinanceDtos {

    private FinanceDtos() {
    }

    // ------------------------------------------------------------------------- seller finance (SCR-226)

    /** {@code SellerInvoice}: kind GOODS|CORRECTION, status ISSUED|PARTIALLY_PAID|PAID|CORRECTED. */
    public record SellerInvoice(String id, String number, String orderId, String orderNumber, String buyer, String kind,
                                String gross, String paid, String balance, String method, String commission,
                                String status, String issuedAt) {
    }

    /**
     * {@code SellerPayout}: status PLANNED|PAID|FAILED; {@code source} STRIPE_TRANSFER|FINANCING|STRIPE_PAYOUT|FORECAST (WS-8),
     * {@code orderNumber} / {@code reference} (transfer or payout id, or the failure code) when known.
     */
    public record SellerPayout(String id, String date, String amount, String status, int invoices, String source,
                               @JsonInclude(JsonInclude.Include.NON_NULL) String orderNumber,
                               @JsonInclude(JsonInclude.Include.NON_NULL) String reference) {

        /** The weekly forecast row (no real transfer behind it yet). */
        public SellerPayout(String id, String date, String amount, String status, int invoices) {
            this(id, date, amount, status, invoices, "FORECAST", null, null);
        }
    }

    public record SellerFinance(List<SellerInvoice> invoices, List<PaymentDtos.SellerPayment> payments,
                                List<SellerPayout> payouts, String receivables, int receivablesCount, String inflowMonth,
                                Number inflowDeltaPct, String commissionMonth, SellerPayout nextPayout) {
    }

    // ------------------------------------------------------------------------- platform finance (SCR-601…608)

    public record PlatformFinanceMonth(String month, Number commission, Number logisticsMargin, Number other) {
    }

    public record Shortcuts(int accruals, int accrualsPending, int rateCategories, String lastRateChange,
                            int unassignedTransfers, int refundsToDo) {
    }

    public record PlatformFinanceSummary(String period, String asOf, String gmv, Number gmvDeltaPct, String revenue,
                                         Number revenueDeltaPct, Number takeRate, Number takeRateDeltaPp,
                                         List<Number> takeRateTarget, int commissionInvoices,
                                         int commissionInvoicesToIssue, List<PlatformFinanceMonth> months,
                                         Shortcuts shortcuts) {
    }

    /** {@code CommissionAccrual}: status ACCRUED|INVOICED|CORRECTION. */
    public record CommissionAccrual(String id, String orderNumber, String sellerName, String orderNet, Number rate,
                                    String commission, String invoiceNumber, String status, String period,
                                    String accruedAt) {
    }

    /** {@code CommissionRate}: status ACTIVE|SCHEDULED; {@code previousRate?} omitted when absent. */
    public record CommissionRate(String categoryId, String category, Number rate, String validFrom, String status,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) Number previousRate, int sellerCount) {
    }

    public record CommissionRateChange(String id, String category, Number from, Number to, String validFrom, String by,
                                       boolean scheduled) {
    }

    public record SetCommissionRateInput(@NotBlank String categoryId, @NotNull BigDecimal rate, @NotBlank String validFrom) {
    }

    /** {@code BankTransfer}: status TO_ASSIGN|NO_MATCH|ASSIGNED; {@code assignedInvoice?}. */
    public record BankTransfer(String id, String bookedAt, String senderAccount, String senderName, String amount,
                               String suggestedInvoice,
                               @JsonInclude(JsonInclude.Include.NON_NULL) String assignedInvoice, String status) {
    }

    public record BankTransferStats(String lastImportAt, int assigned7d, String assigned7dAmount, int overpayments,
                                    String overpaymentsAmount, int unassignedDelta) {
    }

    /** {@code AssignTransferInput} body ({@code transferId} is in the path). */
    public record AssignTransferInput(String transferId, @NotBlank String invoiceNumber) {
    }

    /** {@code ManualRefund}: basisKind DISPUTE|CANCELLED_ORDER, status TO_DO|REFUNDED; {@code refundedAt?}. */
    public record ManualRefund(String id, String number, String basis, String basisKind, String buyerName, String amount,
                               String cardLast4, String status,
                               @JsonInclude(JsonInclude.Include.NON_NULL) String refundedAt) {
    }
}
