package com.marianciuc.nexifly.billing.direct;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Wire shapes of direct invoices. Amounts are decimal strings (2 dp; unit prices 4 dp). The advance and KSeF fields
 * are filled by later tasks; until then they are {@code null}, {@code "0.00"} or {@code false}.
 */
public final class DirectInvoiceDtos {

    private DirectInvoiceDtos() {
    }

    /**
     * {@code kind}: PROFORMA, ADVANCE or DIRECT. {@code amountGross}/{@code paidAt}: advance invoices only.
     * {@code paymentMethod}: PRZELEW (default), GOTOWKA, KARTA. {@code paymentId} (an existing IN payment of the buyer)
     * or {@code payment} (registered with the advance): advance invoices only, never both (WS-4 spec §5.8.1); with
     * either {@code paidAt} is optional and, when given, must equal the payment date. Without both an advance is issued
     * as in WS-3.
     */
    public record IssueInput(UUID salesOrderId, String kind, String amountGross, LocalDate paidAt, String paymentMethod,
                             Boolean splitPayment, UUID paymentId, AdvancePaymentInput payment) {
    }

    /**
     * The payment of an advance invoice registered in the same transaction, for the advance's gross: {@code method}
     * CASH, BANK_TRANSFER, CARD or OTHER; {@code registerId} for CASH only (a KP is created); {@code bankReference} for
     * a bank transfer only; {@code acknowledgedWarnings}: CASH_LIMIT, SPLIT_PAYMENT.
     */
    public record AdvancePaymentInput(String method, LocalDate date, UUID registerId, String bankReference,
                                      List<String> acknowledgedWarnings) {
    }

    /**
     * A line-level correction of a DIRECT (VAT or settlement) or ADVANCE invoice. {@code zeroAll = true} sets every
     * line to quantity 0 (then {@code lines} is ignored); otherwise {@code lines} names the lines that change.
     */
    public record CorrectionInput(String reason, Boolean zeroAll, List<CorrectionLineInput> lines) {
    }

    /**
     * One line of the original invoice and its state after the correction; an absent field stays as it is now (after
     * earlier corrections). {@code quantity} only goes down (≥ 0); price (4 dp) and VAT code may change either way.
     */
    public record CorrectionLineInput(UUID invoiceLineId, String quantity, String unitPriceNet,
                                      String vatCode) {
    }

    /**
     * What to correct after a WZ storno: per order line the invoiced quantity above the issued one, taken off the
     * order's DIRECT invoices from the latest backwards. {@code changed = false} when this invoice needs no change
     * (or is not a non-cancelled DIRECT invoice of an order; {@code lines} is then empty).
     */
    public record CorrectionProposal(String invoiceId, boolean changed, List<ProposalLine> lines) {
    }

    /** Quantities in the invoice line's unit; {@code currentQuantity} after earlier corrections. */
    public record ProposalLine(String invoiceLineId, String salesOrderLineId, String currentQuantity,
                               String proposedQuantity, String unit) {
    }

    /**
     * Settings write. {@code exemptionBasisKind} (USTAWA, DYREKTYWA, INNA) and {@code exemptionBasisText} (at most 256
     * characters) come together or not at all; a blank text is absent. {@code version}: the version read with the
     * settings, optional; a stale one → 409 {@code CONCURRENT_UPDATE}.
     */
    public record InvoiceSettingsInput(String defaultPaymentMethod, String exemptionBasisKind, String exemptionBasisText,
                                       Long version) {
    }

    /** {@code bankAccount} and {@code seller} come from the company's profile and are read-only here. */
    public record InvoiceSettingsView(String defaultPaymentMethod, String exemptionBasisKind, String exemptionBasisText,
                                      String bankAccount, Party seller, long version) {
    }

    public record Party(String name, String nip, String street, String postalCode, String city, String country) {
    }

    /**
     * {@code correctsLineId}: on a row of a correction the id of the line of the original invoice it corrects (the
     * stored {@code corrects_line_id}); null on the lines of every other invoice.
     */
    public record LineView(String id, int lineNo, String salesOrderLineId, String sku, String name, String quantity,
                           String unit, String unitPriceNet, String vatCode, String net, String vat, String gross,
                           String beforeQuantity, String beforeUnitPriceNet, String beforeVatCode, String beforeNet,
                           String correctsLineId) {
    }

    public record RateTotalView(String vatCode, String net, String vat, String gross) {
    }

    public record RefView(String id, String number, String gross) {
    }

    public record AdvanceRefView(String advanceInvoiceId, String number, String deductedGross) {
    }

    public record Actions(boolean canCancel, boolean canCorrect, boolean canRetryKsef) {
    }

    /**
     * Payment fields (WS-4 spec §5.8.4, from {@code InvoiceSettlementState}): {@code payable} = gross − credited,
     * {@code settled}, {@code open} = payable − settled; all three null for what is not a settlement item (pro forma,
     * correction, cancelled invoice), whose {@code paymentStatus} is NOT_APPLICABLE. {@code daysOverdue}: null for
     * non-items and advances, 0 when not overdue, else days since the due day (Warsaw).
     */
    public record DirectInvoiceView(String id, String number, String kind, String faKind, String status,
                                    String salesOrderId, String salesOrderNumber, String counterpartyId, Party seller,
                                    Party buyer, String issuedAt, String saleDate, String saleDateFrom, String dueDate,
                                    String paymentMethod, boolean splitPayment, String bankAccount,
                                    String exemptionBasisKind, String exemptionBasisText, String net, String vat,
                                    String gross, String advanceDeductedGross, String ksefStatus, String ksefNumber,
                                    String ksefErrorCode, String ksefErrorText, String ksefAcceptedAt,
                                    String correctsInvoiceId, String correctsNumber, String reason,
                                    List<LineView> lines, List<RateTotalView> totals, List<RefView> corrections,
                                    List<AdvanceRefView> advances, boolean hasXml, boolean hasUpo, String payable,
                                    String settled, String open, String paymentStatus, Integer daysOverdue,
                                    Actions actions) {
    }

    /**
     * A row of a list. {@code ksefErrorCode}/{@code ksefErrorText} and {@code actions} are those of the full view,
     * computed by the same rules; {@code hasXml} is true for every kind but a pro forma. The payment fields are
     * those of the full view.
     */
    public record DirectInvoiceSummary(String id, String number, String kind, String faKind, String status,
                                       String salesOrderId, String salesOrderNumber, String buyerName, String issuedAt,
                                       String net, String gross, String ksefStatus, String ksefNumber,
                                       String ksefErrorCode, String ksefErrorText, boolean hasXml, String payable,
                                       String settled, String open, String paymentStatus, Integer daysOverdue,
                                       Actions actions) {
    }

    public record OrderLineInvoiced(String orderLineId, int invoicedBase) {
    }

    public record OrderInvoicing(String salesOrderId, List<DirectInvoiceSummary> invoices, List<OrderLineInvoiced> lines,
                                 String advancesGross, String advancesRemainingGross, boolean coveredByAdvances) {
    }

    /** An invoice's FA(3) document and the file name to download it under ({@code FV_2026_12_00001.xml}). */
    public record XmlDocument(String fileName, byte[] content) {
    }
}
