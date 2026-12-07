package com.marianciuc.nexifly.inventory.trade.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The sales-order snapshot billing invoices from ({@code GET /api/v1/internal/inventory/sales-orders/…/invoice-source}). */
public final class InvoiceSourceDtos {

    private InvoiceSourceDtos() {
    }

    /**
     * @param number null for a DRAFT order
     */
    public record InvoiceSourceView(UUID orderId, UUID companyId, String number, String status, LocalDate orderDate,
                                    LocalDate dueDate, int paymentTermDays, String customerRef, BigDecimal totalNet,
                                    BigDecimal totalGross, SourceCounterparty counterparty, List<SourceLine> lines,
                                    List<SourceIssue> issues) {
    }

    /** The current row of the counterparty, address as separate parts. */
    public record SourceCounterparty(UUID id, String name, String nip, String street, String postalCode, String city,
                                     String country) {
    }

    /**
     * @param unit         line unit label
     * @param unitNetPrice per line unit after the discount: {@code round4(netPrice x (1 - discountPct / 100))}
     *                     HALF_EVEN; null if unpriced
     */
    public record SourceLine(UUID orderLineId, int lineNo, UUID productId, String sku, String name, String unit,
                             String baseUnit, int quantity, int baseQuantity, int issuedBase, BigDecimal unitNetPrice,
                             BigDecimal lineNet, BigDecimal lineGross, String vatRate) {
    }

    /** A POSTED WZ document of the order. */
    public record SourceIssue(UUID documentId, String number, LocalDate postedDate, Instant postedAt,
                              List<SourceIssueLine> lines) {
    }

    public record SourceIssueLine(UUID orderLineId, int baseQuantity) {
    }
}
