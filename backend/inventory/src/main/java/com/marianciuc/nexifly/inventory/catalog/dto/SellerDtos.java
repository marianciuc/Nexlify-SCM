package com.marianciuc.nexifly.inventory.catalog.dto;

import java.util.List;
import java.util.Map;

/** Seller catalog shapes = {@code frontend/src/api/catalog/seller-types.ts}. */
public final class SellerDtos {

    private SellerDtos() {
    }

    public record PriceTierValue(int minQty, String unitPrice) {
    }

    public record Reservations(int orders, int quantity) {
    }

    /**
     * status: DRAFT | ACTIVE | PAUSED | ARCHIVED; masterStatus: PROVISIONAL | ACTIVE;
     * priceSource: PRICE_LIST | MARKUP_RULE | MANUAL; batchPolicy: FEFO | FIFO | LIFO.
     */
    public record SellerOffer(String id, String masterProductId, String productName, String gtin, String sku,
                              String category, String unit, String netPrice, String unitCost, double marginPct,
                              int available, String status, String masterStatus, String provisionalUntil,
                              String priceSource, List<PriceTierValue> tiers, int moq, int multiple,
                              String batchPolicy, List<String> warehouseIds, Map<String, String> attributes,
                              Reservations reservations, String updatedAt) {
    }

    public record SellerOfferSummary(long activeTotal, long categories, long lowMargin, long outOfStock) {
    }

    /** status: PROVISIONAL | ACTIVE. */
    public record CatalogProduct(String id, String name, String brand, String gtin, String category, String unit,
                                 String pallet, Integer sellers, String fromPrice, String status, Boolean verified,
                                 Map<String, String> attributes) {
    }

    public record CatalogMatch(CatalogProduct product, double similarity, boolean exact) {
    }

    public record SearchQuery(String gtin, String name) {
    }

    public record CatalogSearchResult(SearchQuery query, CatalogMatch exact, List<CatalogMatch> similar) {
    }

    /** Slim warehouse for the offer wizard ({@code catalog/seller-types.ts:SellerWarehouse}). */
    public record SellerWarehouseRef(String id, String code, String name) {
    }

    // ---------------------------------------------------------------- NewProductDraft (wizard body)

    public record Photo(String id, String name, Long size) {
    }

    public record DraftAttributes(String capacity, String ph, String adrClass, String sds) {
    }

    public record DraftProduct(String name, String brand, String gtin, String category, String unit,
                               DraftAttributes attributes, String grossWeightKg, String dimensionsMm, Integer perPallet,
                               List<Photo> photos) {
    }

    public record DraftOffer(String sku, String batchPolicy, Integer moq, Integer multiple, String warehouseId) {
    }

    /** mode: manual | rule. */
    public record DraftPrice(String mode, String netPrice, String unitCost, String markupPct,
                             List<PriceTierValue> tiers) {
    }

    public record DraftStock(Boolean later, String warehouseId, Integer quantity, String batch, String expiry,
                             String location) {
    }

    /** mode: offer | proposal. */
    public record NewProductDraft(String mode, CatalogProduct masterProduct, DraftProduct product, DraftOffer offer,
                                  DraftPrice price, DraftStock stock, Double bestSimilarity) {
    }

    /** outcome: AUTO_LINKED | IN_REVIEW | PROVISIONAL_CREATED. */
    public record SubmitNewProductResult(String outcome, String proposalId, String offerId, String receiptDraft) {
    }
}
