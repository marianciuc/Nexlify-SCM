package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.inventory.stock.InitialStockPort;

/** New-product wizard „Stan początkowy” → numbered PZ draft (posted later by the warehouse in SCR-307). */
@Component
public class InitialStockAdapter implements InitialStockPort {

    private final StockDocumentService documents;

    public InitialStockAdapter(StockDocumentService documents) {
        this.documents = documents;
    }

    @Override
    public String createReceiptDraft(UUID sellerCompanyId, UUID offerId, UUID warehouseId, int quantity, String batchNo,
                                     LocalDate expiresAt, String location, BigDecimal unitCost) {
        return documents.createInitialReceiptDraft(sellerCompanyId, offerId, warehouseId, quantity, batchNo, expiresAt,
                location, unitCost);
    }
}
