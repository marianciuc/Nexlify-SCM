package com.marianciuc.nexifly.inventory.catalog.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Buyer catalog shapes = {@code frontend/src/api/catalog/offers-types.ts}. */
public final class BuyerCatalogDtos {

    private BuyerCatalogDtos() {
    }

    public record OfferTier(int minQty, String unitPrice) {
    }

    public record SellerSummary(String id, String name, String city, String nip, int score, int ordersCount,
                                boolean verified) {
    }

    /**
     * priceSource: umowa | cennik | prog | bazowa | przetarg. status: ACTIVE | PAUSED | ARCHIVED.
     * The trailing fields are additive extras read by the orders service at checkout (not in the TS type):
     * productName, gtin, vatRate, commissionRatePct, warehouseId (suggested pickup), categoryId (leaf category of the
     * master product, snapshot for OrderSubmitted.lines[] / profit marts) and — for internal calls only —
     * unitCostEstimate. Null extras are omitted.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProductOffer(String id, String masterProductId, SellerSummary seller, String status,
                               List<OfferTier> tiers, String priceSource, int moq, int step, int stock, String unit,
                               String deliveryFrom, double weightKg, String productName, String gtin,
                               Integer vatRate, Integer commissionRatePct, String unitCostEstimate,
                               String warehouseId, String categoryId) {
    }

    public record ProductParam(String label, String value) {
    }

    /** status: ACTIVE | PROVISIONAL | MERGED. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MasterProduct(String id, String name, String gtin, String categoryId, List<String> categoryPath,
                                String status, String mergedIntoId, List<ProductParam> params, int photos,
                                List<ProductOffer> offers, int warehouses) {
    }

    public record CatalogCategory(String id, String name) {
    }

    public record CatalogPage(List<MasterProduct> items, long totalProducts, long totalSellers,
                              List<CatalogCategory> categories, List<SellerSummary> sellers) {
    }
}
