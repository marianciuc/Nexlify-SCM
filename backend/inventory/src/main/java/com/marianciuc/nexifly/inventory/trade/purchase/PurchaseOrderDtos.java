package com.marianciuc.nexifly.inventory.trade.purchase;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Request/response shapes of the purchase orders. */
public final class PurchaseOrderDtos {

    private PurchaseOrderDtos() {
    }

    /**
     * {@code orderDate} null = today; {@code expectedDate} is never defaulted. The lines replace the stored ones.
     */
    public record PurchaseOrderInput(UUID counterpartyId, UUID warehouseId, LocalDate orderDate,
                                     LocalDate expectedDate, String supplierRef, String note, List<LineInput> lines) {
    }

    /**
     * {@code unit} blank = the base unit of the product. {@code netPrice} (per line unit) absent = the last purchase
     * price of the product (this supplier's, else any supplier's); null on the stored line when there is none.
     */
    public record LineInput(UUID productId, String unit, Integer quantity, BigDecimal netPrice) {
    }

    public record LineView(String id, int lineNo, String productId, String sku, String name, String unit, int quantity,
                           int baseQuantity, int receivedBase, int overReceivedBase, BigDecimal netPrice,
                           String vatRate, BigDecimal lineNet, BigDecimal lineVat, BigDecimal lineGross) {
    }

    /** A stock document (PZ) received for the order. */
    public record DocRef(String id, String number, String type, String status) {
    }

    public record PurchaseOrderView(String id, String number, String status, String counterpartyId,
                                    String counterpartyName, String warehouseId, String warehouseCode,
                                    LocalDate orderDate, LocalDate expectedDate, String supplierRef, String note,
                                    BigDecimal totalNet, BigDecimal totalVat, BigDecimal totalGross,
                                    List<LineView> lines, List<DocRef> documents) {
    }

    /** A row of the order list. */
    public record PurchaseOrderSummary(String id, String number, String status, String counterpartyId,
                                       String counterpartyName, String warehouseId, LocalDate orderDate,
                                       LocalDate expectedDate, BigDecimal totalNet, BigDecimal totalGross,
                                       int lineCount) {
    }
}
