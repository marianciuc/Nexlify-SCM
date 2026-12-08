package com.marianciuc.nexifly.inventory.trade.replenishment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The replenishment snapshot analytics reads ({@code GET /api/v1/internal/inventory/companies/{id}/replenishment-snapshot}). */
public final class ReplenishmentSnapshotDtos {

    private ReplenishmentSnapshotDtos() {
    }

    public record ReplenishmentSnapshot(Instant asOf, List<ProductStock> products) {
    }

    /**
     * Stock of a product summed over the company's warehouses. {@code avgUnitCost} is null at zero stock,
     * {@code lastReceiptAt}, {@code lastIssueAt} and {@code lastSupplier} are null without history; {@code ageing}
     * always holds the five buckets in order.
     */
    public record ProductStock(UUID productId, String sku, String name, String baseUnit, String groupName,
                               String status, int onHand, int reserved, int blocked, int available, int onOrder,
                               BigDecimal valueNet, BigDecimal avgUnitCost, List<AgeBucket> ageing,
                               Instant lastReceiptAt, Instant lastIssueAt, List<Level> levels,
                               SupplierRef lastSupplier) {
    }

    /** {@code bucket} is one of D0_30, D31_90, D91_180, D181_365, D365_PLUS (days by Warsaw dates). */
    public record AgeBucket(String bucket, int qty, BigDecimal valueNet) {
    }

    public record Level(UUID warehouseId, String code, Integer reorderPoint, Integer maxLevel, Integer reorderQty) {
    }

    public record SupplierRef(UUID id, String name) {
    }
}
