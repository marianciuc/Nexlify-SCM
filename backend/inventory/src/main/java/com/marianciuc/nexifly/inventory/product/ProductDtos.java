package com.marianciuc.nexifly.inventory.product;

import java.math.BigDecimal;

/** Request/response shapes of {@code /api/v1/inventory/products}. */
public final class ProductDtos {

    private ProductDtos() {
    }

    public record ProductInput(String sku, String name, String gtin, String groupName, String brand,
                               String categoryId, String baseUnit, String vatRate, String batchPolicy,
                               Integer minShelfDays, BigDecimal weightKg, BigDecimal grossWeightKg,
                               String dimensionsMm, BigDecimal salePriceNet,
                               Boolean clearSalePrice) {

        /** Input without a sale price (importers and tests that never set one). */
        public ProductInput(String sku, String name, String gtin, String groupName, String brand,
                            String categoryId, String baseUnit, String vatRate, String batchPolicy,
                            Integer minShelfDays, BigDecimal weightKg, BigDecimal grossWeightKg,
                            String dimensionsMm) {
            this(sku, name, gtin, groupName, brand, categoryId, baseUnit, vatRate, batchPolicy, minShelfDays,
                    weightKg, grossWeightKg, dimensionsMm, null, null);
        }

        /** Input with a sale price and no clear flag (keeps the stored price when the price is null). */
        public ProductInput(String sku, String name, String gtin, String groupName, String brand,
                            String categoryId, String baseUnit, String vatRate, String batchPolicy,
                            Integer minShelfDays, BigDecimal weightKg, BigDecimal grossWeightKg,
                            String dimensionsMm, BigDecimal salePriceNet) {
            this(sku, name, gtin, groupName, brand, categoryId, baseUnit, vatRate, batchPolicy, minShelfDays,
                    weightKg, grossWeightKg, dimensionsMm, salePriceNet, null);
        }
    }

    /**
     * @param published   an {@code offers} row with this id exists and is not ARCHIVED
     * @param offerStatus status of that offer, null without one
     */
    public record ProductView(String id, String sku, String name, String gtin, String groupName, String brand,
                              String categoryId, String baseUnit, String baseUnitLabel, String vatRate,
                              String batchPolicy, int minShelfDays, BigDecimal weightKg, BigDecimal grossWeightKg,
                              String dimensionsMm, String status, BigDecimal unitCost, boolean published,
                              String offerStatus, BigDecimal salePriceNet) {
    }
}
