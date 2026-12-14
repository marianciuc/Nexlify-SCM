package com.marianciuc.nexifly.inventory.stock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Creates a draft goods receipt (PZ) for the initial stock entered in the new-product wizard
 * (SCR-210 "Stan początkowy"). Implemented by the stock-documents module; returns the PZ draft number
 * ({@code SubmitNewProductResult.receiptDraft}). Callers obtain it via {@code ObjectProvider} and use
 * {@code null} when no implementation is present.
 */
public interface InitialStockPort {

    String createReceiptDraft(UUID sellerCompanyId, UUID offerId, UUID warehouseId, int quantity, String batchNo,
                              LocalDate expiresAt, String location, BigDecimal unitCost);
}
