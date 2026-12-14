package com.marianciuc.nexifly.inventory.documents;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Wire shapes of {@code frontend/src/api/warehouse/{batches,documents,stocktakes}.ts}. Optional TS fields ({@code x?:})
 * are omitted when absent; {@code T | null} fields are always present.
 */
public final class DocumentDtos {

    private DocumentDtos() {
    }

    // ------------------------------------------------------------------ batches.ts

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BatchMovementView(
            String id,
            String at,
            String documentNo,
            String documentType,
            String target,
            String targetShort,
            String orderNo,
            String buyerName,
            Boolean delivered,
            int quantity,
            int balanceAfter,
            String unitCost) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BatchView(
            String id,
            String batchNo,
            String productName,
            String gtin,
            String warehouseCode,
            String warehouseName,
            String receiptNo,
            String receivedAt,
            String supplierName,
            @JsonInclude(JsonInclude.Include.ALWAYS) String expiresAt,
            String location,
            int received,
            int onHand,
            int blocked,
            String blockReason,
            String unitCost,
            String pendingCostDelta,
            Integer costCorrections,
            String status,
            List<BatchMovementView> movements,
            String recalledAt,
            String recallReason) {
    }

    public record BlockBatchInput(Integer quantity, String reason, String note) {
    }

    /** BL-50 recall (DLG-304): reason required, note optional. */
    public record RecallBatchInput(String reason, String note) {
    }

    /** One batch the recall marked RECALLED: the requested one and the batches its stock moved into by MM. */
    public record RecalledBatch(String batchId, String batchNo, String warehouseCode, int onHand, int reserved,
                                int blocked) {
    }

    /** An order on the forward trace of the recalled stock: issued by WZ and/or still reserved. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RecallAffectedOrder(String orderId, String orderNo, String buyerCompanyId, String buyerName,
                                      int issuedQty, int reservedQty) {
    }

    /** Answer of {@code POST /inventory/batches/{id}/recall}: what was recalled and who is affected. */
    public record BatchRecallView(String batchId, String batchNo, String offerId, String status, String reason,
                                  String recalledAt, List<RecalledBatch> recalledBatches,
                                  List<RecallAffectedOrder> affectedOrders, List<String> affectedBuyerCompanyIds) {
    }

    // ------------------------------------------------------------------ documents.ts

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StockDocLineInput(
            String id,
            String productId,
            String productName,
            String shortName,
            String gtin,
            String unit,
            String batchNo,
            String expiresAt,
            Integer quantity,
            String price,
            Double weightKgPerUnit,
            String location,
            String orderLineId) {

        public StockDocLineInput(String id, String productId, String productName, String shortName, String gtin,
                                 String unit, String batchNo, String expiresAt, Integer quantity, String price,
                                 Double weightKgPerUnit, String location) {
            this(id, productId, productName, shortName, gtin, unit, batchNo, expiresAt, quantity, price,
                    weightKgPerUnit, location, null);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StockDocCost(String id, String kind, String note, String amount, String key) {
    }

    public record CostCorrection(String costKind, String amount, String key) {
    }

    public record StockDocInput(
            String id,
            String type,
            String warehouseCode,
            String targetWarehouseCode,
            String supplierName,
            String supplierDocNo,
            String date,
            String reason,
            String transport,
            String note,
            List<StockDocLineInput> lines,
            List<StockDocCost> costs,
            String refDocNo,
            CostCorrection correction,
            String counterpartyId) {

        public StockDocInput(String id, String type, String warehouseCode, String targetWarehouseCode,
                             String supplierName, String supplierDocNo, String date, String reason, String transport,
                             String note, List<StockDocLineInput> lines, List<StockDocCost> costs, String refDocNo,
                             CostCorrection correction) {
            this(id, type, warehouseCode, targetWarehouseCode, supplierName, supplierDocNo, date, reason, transport,
                    note, lines, costs, refDocNo, correction, null);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StockDocLineView(
            String id,
            /** The product of the line ({@code products.id}, stored in the {@code offer_id} column); null while unresolved. */
            String productId,
            String productName,
            String shortName,
            String gtin,
            String unit,
            String batchNo,
            @JsonInclude(JsonInclude.Include.ALWAYS) String expiresAt,
            int quantity,
            String price,
            double weightKgPerUnit,
            String allocated,
            String unitCost,
            String value,
            Integer enteredQuantity,
            String enteredUnit,
            String enteredUnitLabel,
            String enteredPrice,
            /** {@code STOCKTAKE_MIXUP} on the lines of an accepted mix-up pair. */
            String reason,
            /** The {@code id} of the other line of a compensated pair. */
            String linkedLineId,
            String orderLineId) {
    }

    public record AutoCreated(String tripNo) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StockDocumentView(
            String id,
            @JsonInclude(JsonInclude.Include.ALWAYS) String number,
            String type,
            String status,
            String warehouseCode,
            String targetWarehouseCode,
            String supplierName,
            String supplierDocNo,
            String date,
            String reason,
            String transport,
            String note,
            List<StockDocCost> costs,
            String refDocNo,
            CostCorrection correction,
            String counterparty,
            String orderNo,
            List<StockDocLineView> lines,
            String value,
            String createdBy,
            String postedAt,
            String postedBy,
            AutoCreated autoCreated,
            String counterpartyId,
            String salesOrderId,
            String purchaseOrderId,
            String tradeOrderNo) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RelatedDocument(
            String id,
            String number,
            String type,
            String status,
            String kind,
            String batchNo,
            Integer quantity) {
    }

    /** {@code StockDocumentDetail = StockDocument & {related}} — flattened. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StockDocumentDetailView(
            String id,
            @JsonInclude(JsonInclude.Include.ALWAYS) String number,
            String type,
            String status,
            String warehouseCode,
            String targetWarehouseCode,
            String supplierName,
            String supplierDocNo,
            String date,
            String reason,
            String transport,
            String note,
            List<StockDocCost> costs,
            String refDocNo,
            CostCorrection correction,
            String counterparty,
            String orderNo,
            List<StockDocLineView> lines,
            String value,
            String createdBy,
            String postedAt,
            String postedBy,
            AutoCreated autoCreated,
            String counterpartyId,
            String salesOrderId,
            String purchaseOrderId,
            String tradeOrderNo,
            List<RelatedDocument> related) {

        static StockDocumentDetailView of(StockDocumentView d, List<RelatedDocument> related) {
            return new StockDocumentDetailView(d.id(), d.number(), d.type(), d.status(), d.warehouseCode(),
                    d.targetWarehouseCode(), d.supplierName(), d.supplierDocNo(), d.date(), d.reason(), d.transport(),
                    d.note(), d.costs(), d.refDocNo(), d.correction(), d.counterparty(), d.orderNo(), d.lines(),
                    d.value(), d.createdBy(), d.postedAt(), d.postedBy(), d.autoCreated(), d.counterpartyId(), d.salesOrderId(), d.purchaseOrderId(),
                    d.tradeOrderNo(), related);
        }
    }

    public record CancelInput(String reason) {
    }

    // ------------------------------------------------------------------ stocktakes.ts

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StocktakeLineView(
            String id,
            String location,
            String batchNo,
            String productName,
            int expected,
            @JsonInclude(JsonInclude.Include.ALWAYS) Integer counted,
            Boolean recounted,
            String unitCost,
            String reservedOrderNo,
            String productId,
            /** true on a line added during counting. */
            Boolean added,
            String addedBy,
            String addedAt) {
    }

    public record PostedTotals(int differences, String value) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StocktakeView(
            String id,
            String number,
            String warehouseCode,
            @JsonInclude(JsonInclude.Include.ALWAYS) String zoneId,
            String startedAt,
            int positions,
            String counterName,
            boolean blind,
            String status,
            List<StocktakeLineView> lines,
            PostedTotals posted) {
    }

    public record StartStocktakeInput(String warehouseCode, String zoneId, Boolean blind, String counterName) {
    }

    public record SaveCountsInput(Map<String, Integer> counts) {
    }

    public record RecountInput(String lineId) {
    }

    public record AddStocktakeLineInput(String productId, String locationId, Integer counted) {
    }
}
