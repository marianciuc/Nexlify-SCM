package com.marianciuc.nexifly.analytics.forecast.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Analytics' own mirror of inventory's replenishment snapshot (spec 5.10); no inventory class is imported.
 * {@code valueNet} is a cost field. {@code ageing} holds the buckets D0_30, D31_90, D91_180, D181_365, D365_PLUS.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InventorySnapshot(Instant asOf, List<ProductStock> products) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProductStock(UUID productId, String sku, String name, String baseUnit, String groupName,
                               String status, int onHand, int reserved, int blocked, int available, int onOrder,
                               BigDecimal valueNet, BigDecimal avgUnitCost, List<AgeBucket> ageing,
                               Instant lastReceiptAt, Instant lastIssueAt, List<Level> levels,
                               SupplierRef lastSupplier) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AgeBucket(String bucket, int qty, BigDecimal valueNet) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Level(UUID warehouseId, String code, Integer reorderPoint, Integer maxLevel, Integer reorderQty) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SupplierRef(UUID id, String name) {
    }
}
