package com.marianciuc.nexifly.analytics.forecast.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One purchase-receipt (PZ) document of a purchase order, input of {@link LeadTimeEstimator} (spec §5.8). */
public record ReceiptLine(UUID documentId, String documentNumber, UUID purchaseOrderId, String purchaseOrderNumber,
        UUID supplierId, String supplierName, LocalDate orderDate, Instant sentAt, Instant postedAt,
        boolean reversed) {
}
