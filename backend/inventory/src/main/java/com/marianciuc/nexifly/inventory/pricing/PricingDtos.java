package com.marianciuc.nexifly.inventory.pricing;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;

/** Shapes of {@code frontend/src/api/catalog/seller-pricing-types.ts} and {@code orders/buyer-docs-types.ts:PriceAgreement}. */
public final class PricingDtos {

    private PricingDtos() {
    }

    public record OfferMarginOverride(String reason, String validUntil, String comment, String approvedBy,
                                      String approvedAt, String netPrice) {
    }

    /** event: created | manual | rule | tiers | override; source: PRICE_LIST | MARKUP_RULE | MANUAL. */
    public record PriceHistoryEntry(String at, String netPrice, String source, String by, String event) {
    }

    public record OfferWarehouseStock(String code, String name, int available, int reserved) {
    }

    public record OfferPackaging(int unitsPerCarton, int cartonsPerPallet, String grossWeightKg, String dimensionsMm) {
    }

    /** kind: priceList | contract. */
    public record ChannelPrice(String kind, String id, String name, String netPrice, Integer minQty,
                               Integer buyersCount, String validTo) {
    }

    /** mode: manual | rule. */
    public record OfferDetail(SellerDtos.SellerOffer offer, String mode, OfferMarginOverride override,
                              List<PriceHistoryEntry> history, List<OfferWarehouseStock> stock, int leadTimeDays,
                              OfferPackaging packaging, List<ChannelPrice> channels, MarkupRuleDto rule,
                              ChannelPrice lowestChannel, boolean packagingEditable) {
    }

    public record PriceListItem(String offerId, String netPrice) {
    }

    public record PriceListDto(String id, String name, List<String> buyers, String validFrom, String validTo,
                               boolean draft, List<PriceListItem> items) {
    }

    /** scope: category | product | all; rounding: 0.01 | 0.05 | 0.10 | 1.00. */
    public record MarkupRuleDto(String id, String scope, String target, double markupPct, double minMarginPct,
                                String rounding, String exampleCost) {
    }

    public record ContractLine(String offerId, String netPrice, int minQty) {
    }

    /** event: created | lineAdded | updated | ended. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ContractHistoryEntry(String at, String by, String event, String subject) {
    }

    public record PriceContractDto(String id, String number, String buyer, List<ContractLine> lines, String validFrom,
                                   String validTo, boolean ended, List<ContractHistoryEntry> history) {
    }

    /** 422 MARGIN_BELOW_MIN payload (serialized as JSON into {@code detail}). */
    public record MarginViolation(String offerId, String productName, double marginPct, String minPrice) {
    }

    /** status: ACTIVE | EXPIRING | EXPIRED. */
    public record PriceAgreement(String id, String number, String sellerName, String masterProductId,
                                 String productName, String price, String catalogPrice, int minQuantity, String unit,
                                 String validFrom, String validTo, String status, String signedBy, String terms) {
    }

    // ---------------------------------------------------------------- request bodies

    /** mode: manual | rule. */
    public record SaveOfferPriceInput(String mode, String netPrice) {
    }

    public record SaveTiersInput(List<SellerDtos.PriceTierValue> tiers) {
    }

    public record OverrideMarginInput(String netPrice, String reason, String validUntil, String comment) {
    }

    /** {@code packaging} is optional (MOQ / multiple only); when sent it is written to the master product. */
    public record SavePackagingInput(Integer moq, Integer multiple, OfferPackaging packaging) {
    }

    public record SavePriceListInput(String id, String name, List<String> buyers, String validFrom, String validTo,
                                     Boolean draft, List<PriceListItem> items) {
    }

    public record SaveMarkupRuleInput(String id, String scope, String target, Double markupPct, Double minMarginPct,
                                      String rounding, String exampleCost) {
    }

    public record SaveContractInput(String id, String buyer, String offerId, String netPrice, Integer minQty,
                                    String validFrom, String validTo) {
    }
}
