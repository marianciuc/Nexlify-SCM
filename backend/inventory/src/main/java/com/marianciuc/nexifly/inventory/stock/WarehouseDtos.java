package com.marianciuc.nexifly.inventory.stock;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

/** {@code frontend/src/api/warehouse/warehouses.ts}, {@code warehouse/types.ts:StockLevel}, {@code analytics/seller-types.ts:LowStockItem}. */
public final class WarehouseDtos {

    private WarehouseDtos() {
    }

    public record SellerWarehouse(String id, String code, String name, String address, Double lat, Double lng,
                                  int docks, String hours, String zones, String stockValue, int fillPct) {
    }

    public record Pin(Double lat, Double lng) {
    }

    public record SellerWarehouseInput(String id, String code, String name, String address, Integer docks,
                                       String hours, String zones, Pin pin) {
    }

    public record StockBatch(String batchNo, String expiresAt, String location, int onHand, int blocked) {
    }

    /** notify: WSV | SAL | OWN. */
    public record StockLevel(String id, String productName, String gtin, String warehouseCode, int onHand,
                             int reserved, int blocked, Integer inTransit, int reorderPoint,
                             Integer max, Integer reorderQty,
                             @JsonProperty("notify") List<String> notifyRoles,
                             String value, List<StockBatch> batches) {
    }

    /**
     * {@code PUT /stock-levels/{id}}: min = reorder point, max and reorderQty optional. {@code source}: absent =
     * MANUAL, or FORECAST (with the optional {@code forecastRunId}); IMPORT is reserved for the server.
     */
    public record StockLevelBoundsInput(Integer min, Integer max, Integer reorderQty, String source,
                                        java.util.UUID forecastRunId) {
    }

    /** One change of the reorder point / max level / reorder quantity of a stock level (V30). */
    public record StockLevelChangeView(String id, String at, String actorEmail, String source, String forecastRunId,
                                       String warehouseId, String warehouseCode, Integer oldReorderPoint,
                                       Integer newReorderPoint, Integer oldMaxLevel, Integer newMaxLevel,
                                       Integer oldReorderQty, Integer newReorderQty) {
    }

    /** Id of the stock-level row (the id of {@code GET /stock-levels}). */
    public record StockLevelRef(String id) {
    }

    public record ReorderPointInput(Integer reorderPoint, @JsonProperty("notify") List<String> notifyRoles) {
    }

    /** kind: low | rebalance. */
    public record LowStockItem(String offerId, String productName, String warehouse, int available, int reorderPoint,
                               int coverageDays, String kind) {
    }
}
