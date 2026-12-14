package com.marianciuc.nexifly.inventory.documents;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Wire shapes of the stock valuation and the batch traceability endpoints (vault note 34 §6, §8, §9). 💰 keys
 * ({@code unitCost}, {@code value}, {@code totalValue}, {@code avgUnitCost}) are removed by {@code CostFieldsAdvice}
 * for roles without the cost right (T-WMS-08) — the quantities stay.
 */
public final class LedgerDtos {

    private LedgerDtos() {
    }

    // ------------------------------------------------------------------ GET /inventory/valuation

    /** One cost layer (batch) of the valuation. */
    public record ValuationLayer(String batchId, String batchNo, String receiptNo, String receivedAt, String expiresAt,
                                 int quantity, String unitCost, String value) {
    }

    /** Offer × warehouse: quantity on hand at the date, value = Σ quantity × unit cost of its layers. */
    public record ValuationLine(String offerId, String productName, String gtin, String warehouseCode, int quantity,
                                String avgUnitCost, String value, List<ValuationLayer> layers) {
    }

    public record ValuationWarehouse(String warehouseCode, String warehouseName, int quantity, String value) {
    }

    /**
     * {@code method = BATCH_LAYER}: specific identification with batch = FIFO cost layer (ADR-027, note 34 §6);
     * {@code source = LEDGER} when the date is in the past and quantities/costs are replayed from the batch cards,
     * {@code CURRENT} for "now".
     */
    public record StockValuation(String at, String method, String source, String currency, String warehouseCode,
                                 int totalQuantity, String totalValue, List<ValuationWarehouse> warehouses,
                                 List<ValuationLine> lines) {
    }

    // ------------------------------------------------------------------ trace

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TraceDocument(String documentId, String documentNo, String documentType, String counterparty,
                                String at, Integer quantity, String unitCost) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TraceMovement(String id, String at, String documentNo, String documentType, String target,
                                int quantity, int balanceAfter, String unitCost, String orderId, String orderNo,
                                String buyerCompanyId, String buyerName, Boolean delivered) {
    }

    /** Open (holding) reservation of an order on the batch. */
    public record TraceReservation(String reservationId, String orderId, String orderNo, String status, int quantity) {
    }

    /** Goods issued to an order (WZ) with the shipments that took them (logistic tracking is queried by the UI). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TraceIssue(String orderId, String orderNo, String buyerCompanyId, String buyerName,
                             List<String> wzNumbers, List<String> shipmentIds, int quantity, String lastAt,
                             Boolean delivered) {
    }

    /** Write-off / surplus / stocktake correction (RW, PW, INW) on the batch. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TraceAdjustment(String documentNo, String documentType, int quantity, String at, String reason) {
    }

    /** Inter-warehouse move: FORWARD → the batch it landed in; BACKWARD → the batch it came from. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TraceTransfer(String documentNo, String fromWarehouseCode, String toWarehouseCode, int quantity,
                                String at, BatchTraceNode batch, Boolean truncated) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BatchTraceNode(String batchId, String batchNo, String offerId, String productName, String gtin,
                                 String warehouseCode, String receivedAt, String expiresAt, int received, int onHand,
                                 int reserved, int blocked, String unitCost, String status, TraceDocument receipt,
                                 List<TraceMovement> movements, List<TraceReservation> reservations,
                                 List<TraceIssue> issues, List<TraceAdjustment> adjustments,
                                 List<TraceTransfer> transfers) {
    }

    /** {@code GET /inventory/batches/{id}/trace?direction=FORWARD|BACKWARD}. */
    public record BatchTrace(String direction, int maxDepth, BatchTraceNode batch) {
    }

    /** One batch an order was served (or is reserved) from — backward trace of an order. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OrderTraceLine(String batchId, String batchNo, String offerId, String productName, String gtin,
                                 String warehouseCode, String expiresAt, int issuedQty, int reservedQty,
                                 String issuedAt, String unitCost, List<String> wzNumbers, List<String> shipmentIds,
                                 TraceDocument receipt, String supplierName, List<TraceTransfer> origin) {
    }

    /** {@code GET /inventory/trace/orders/{orderId}}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OrderTrace(String orderId, String orderNo, String buyerName, List<OrderTraceLine> lines) {
    }
}
