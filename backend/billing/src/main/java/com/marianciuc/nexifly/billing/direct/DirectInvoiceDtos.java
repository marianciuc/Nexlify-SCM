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
     * {@code paymentMethod}: PRZELEW (default), GOTOWKA, KARTA.
     */
    public record IssueInput(UUID salesOrderId, String kind, String amountGross, LocalDate paidAt, String paymentMethod,
                             Boolean splitPayment) {
    }

    public record Party(String name, String nip, String street, String postalCode, String city, String country) {
    }

    public record LineView(String id, int lineNo, String salesOrderLineId, String sku, String name, String quantity,
                           String unit, String unitPriceNet, String vatCode, String net, String vat, String gross,
                           String beforeQuantity, String beforeUnitPriceNet, String beforeVatCode, String beforeNet) {
    }

    public record RateTotalView(String vatCode, String net, String vat, String gross) {
    }

    public record RefView(String id, String number, String gross) {
    }

    public record AdvanceRefView(String advanceInvoiceId, String number, String deductedGross) {
    }

    public record Actions(boolean canCancel, boolean canCorrect, boolean canRetryKsef) {
    }

    public record DirectInvoiceView(String id, String number, String kind, String faKind, String status,
                                    String salesOrderId, String salesOrderNumber, String counterpartyId, Party seller,
                                    Party buyer, String issuedAt, String saleDate, String saleDateFrom, String dueDate,
                                    String paymentMethod, boolean splitPayment, String bankAccount,
                                    String exemptionBasisKind, String exemptionBasisText, String net, String vat,
                                    String gross, String advanceDeductedGross, String ksefStatus, String ksefNumber,
                                    String ksefErrorCode, String ksefErrorText, String ksefAcceptedAt,
                                    String correctsInvoiceId, String correctsNumber, String reason,
                                    List<LineView> lines, List<RateTotalView> totals, List<RefView> corrections,
                                    List<AdvanceRefView> advances, boolean hasXml, boolean hasUpo, Actions actions) {
    }

    public record DirectInvoiceSummary(String id, String number, String kind, String faKind, String status,
                                       String salesOrderId, String salesOrderNumber, String buyerName, String issuedAt,
                                       String net, String gross, String ksefStatus, String ksefNumber) {
    }

    public record OrderLineInvoiced(String orderLineId, int invoicedBase) {
    }

    public record OrderInvoicing(String salesOrderId, List<DirectInvoiceSummary> invoices, List<OrderLineInvoiced> lines,
                                 String advancesGross, String advancesRemainingGross, boolean coveredByAdvances) {
    }
}
