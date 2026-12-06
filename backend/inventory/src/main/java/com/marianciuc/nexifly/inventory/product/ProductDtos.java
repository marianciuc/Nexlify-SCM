package com.marianciuc.nexifly.inventory.product;

import java.math.BigDecimal;

/** Request/response shapes of {@code /api/v1/inventory/products}. */
public final class ProductDtos {

    private ProductDtos() {
    }

    public record ProductInput(String sku, String name, String gtin, String groupName, String brand,
                               String categoryId, String baseUnit, String vatRate, String batchPolicy,
                               Integer minShelfDays, BigDecimal weightKg, BigDecimal grossWeightKg,
                               String dimensionsMm) {
    }

    /**
     * @param published   an {@code offers} row with this id exists and is not ARCHIVED
     * @param offerStatus status of that offer, null without one
     */
    public record ProductView(String id, String sku, String name, String gtin, String groupName, String brand,
                              String categoryId, String baseUnit, String baseUnitLabel, String vatRate,
                              String batchPolicy, int minShelfDays, BigDecimal weightKg, BigDecimal grossWeightKg,
                              String dimensionsMm, String status, BigDecimal unitCost, boolean published,
                              String offerStatus) {
    }
}
