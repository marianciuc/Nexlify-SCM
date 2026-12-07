package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The sales order as inventory sees it at this moment (the same JSON as inventory's {@code InvoiceSourceView}).
 *
 * @param number null while the order is a DRAFT
 */
public record InvoiceSource(UUID orderId, UUID companyId, String number, String status, LocalDate orderDate,
                            LocalDate dueDate, int paymentTermDays, String customerRef, BigDecimal totalNet,
                            BigDecimal totalGross, Counterparty counterparty, List<Line> lines, List<Issue> issues) {

    /** The customer's current row, the address in separate parts. */
    public record Counterparty(UUID id, String name, String nip, String street, String postalCode, String city,
                               String country) {
    }

    /**
     * @param unit         line unit label
     * @param unitNetPrice per line unit after the line discount, scale 4; null if the line is unpriced
     */
    public record Line(UUID orderLineId, int lineNo, UUID productId, String sku, String name, String unit,
                       String baseUnit, int quantity, int baseQuantity, int issuedBase, BigDecimal unitNetPrice,
                       BigDecimal lineNet, BigDecimal lineGross, String vatRate) {
    }

    /** A POSTED WZ document of the order ({@code postedDate} in Europe/Warsaw). */
    public record Issue(UUID documentId, String number, LocalDate postedDate, Instant postedAt,
                        List<IssueLine> lines) {
    }

    public record IssueLine(UUID orderLineId, int baseQuantity) {
    }
}
