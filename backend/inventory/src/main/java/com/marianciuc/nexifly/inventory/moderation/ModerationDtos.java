package com.marianciuc.nexifly.inventory.moderation;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;

/**
 * Shapes of {@code frontend/src/api/catalog/seller-types.ts} (seller proposals), {@code platform/types.ts}
 * (moderation) and {@code platform/catalog-admin-types.ts} (duplicates, attributes, master products).
 */
public final class ModerationDtos {

    private ModerationDtos() {
    }

    // ------------------------------------------------------------------ seller (catalog/seller-types.ts)

    /** status: SUBMITTED | AUTO_LINKED | IN_REVIEW | PROVISIONAL_CREATED | APPROVED | LINKED | REJECTED. */
    public record SellerProposal(String id, String productName, String gtin, String status, String submittedAt,
                                 String expiresAt, String linkedProductName, String rejectReason,
                                 SellerDtos.NewProductDraft draft, List<ProductProposal.HistoryEntry> history) {
    }

    // ------------------------------------------------------------------ moderation (platform/types.ts)

    public record ProposalAttributes(String volumeL, String ph, String weightKg) {
    }

    public record ProposalCandidate(String productId, String name, String gtin, double similarity,
                                    ProposalAttributes attributes,
                                    @JsonInclude(JsonInclude.Include.NON_NULL) Boolean mergeCycle) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Resolution(String decidedAt, String linkedProductId, String reason, String comment) {
    }

    /** status: IN_REVIEW | PROVISIONAL_CREATED | APPROVED | LINKED | REJECTED. */
    public record AdminProposal(String id, String name, String gtin, String sellerName, int sellerScore,
                                String status, double duplicateScore, Integer salesCount, int activeOffers,
                                int ordersInProgress, String onSaleSince, String submittedAt, String slaDueAt,
                                String brand, String categoryId, List<String> categoryPath, String unit,
                                int palletQty, boolean sdsAttached, ProposalAttributes attributes,
                                List<ProposalCandidate> candidates, List<ProductProposal.PhotoRef> photos,
                                Resolution resolution) {
    }

    public record ModerationStats(long inQueue, long provisionalOnSale, long duplicates, long overdue,
                                  long approved7d, long linked7d) {
    }

    public record CatalogCategoryOption(String id, List<String> path) {
    }

    public record ApproveRequest(String name, String categoryId, Map<String, String> attributes) {
    }

    public record LinkRequest(String masterProductId) {
    }

    /** reason: DUPLICATE | INCOMPLETE | POLICY | WRONG_CATEGORY | OTHER. */
    public record RejectRequest(String reason, String comment) {
    }

    // ------------------------------------------------------------------ catalog admin (platform/catalog-admin-types.ts)

    public record CatalogAdminCategory(String id, String name, int inheritedAttributes, long productCount) {
    }

    /** type: TEXT | NUMBER | NUMBER_UNIT | LIST | FILE | BOOLEAN. */
    public record CategoryAttributeView(String id, String categoryId, String name, String type, String unit,
                                        boolean required, boolean filterable, List<String> values) {
    }

    public record SaveCategoryAttributeRequest(String name, String type, String unit, Boolean required,
                                               Boolean filterable, List<String> values) {
    }

    public record CatalogOfferSummary(String id, String sellerName, String price, int moq) {
    }

    public record DuplicateCard(String productId, String name, String gtin, String brand, String capacity,
                                Integer capacityMl, String categoryName, int photos,
                                List<CatalogOfferSummary> offers, int watchers) {
    }

    /** status: PENDING | DIFFERENT | MERGED. */
    public record DuplicatePairView(String id, double score, String status, String categoryId, String detectedAt,
                                    DuplicateCard a, DuplicateCard b) {
    }

    /** choices: name | gtin | brand | capacity | category | photos → "A" | "B" (default A). */
    public record MergeRequest(Map<String, String> choices) {
    }

    public record BrandSynonyms(String brand, List<String> aliases) {
    }

    /** kind: CREATED | CATEGORY | MERGED | EDITED | DISCONTINUED. */
    public record ProductHistoryEntry(String id, String kind,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) String subject, String at,
                                      String actor) {
    }

    /** status: PROVISIONAL | ACTIVE | MERGED | REJECTED | DISCONTINUED. */
    public record MasterProductAdmin(String id, String name, String gtin, String brand, String categoryId,
                                     String categoryName, Double volumeL, String application, String status,
                                     boolean phasingOut, int offers, String updatedAt,
                                     List<BrandSynonyms> brandSynonyms, List<ProductHistoryEntry> history) {
    }

    public record UpdateMasterProductRequest(String name, String brand, Double volumeL, String application) {
    }
}
