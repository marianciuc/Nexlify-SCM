package com.marianciuc.nexifly.inventory.moderation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Catalog events on {@code inventory-events} (vault 33 §9, note 06 §4.7) — written to the outbox in the caller's TX. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class ModerationEvents {

    /** Polish standard VAT rate (offers carry no own rate yet); percent points as a JSON number (events convention). */
    private static final int DEFAULT_VAT_RATE = 23;

    /** {@code MasterProductMerged.offerMoves[]}; {@code sellerCompanyId} = owner of the moved offer (notification). */
    public record OfferMove(String offerId, String sellerCompanyId, boolean fromOfferArchived, String targetOfferId) {
    }

    private final OutboxWriter outbox;
    private final String topic;
    private final com.marianciuc.nexifly.inventory.catalog.CategoryTree categoryTree;

    public ModerationEvents(OutboxWriter outbox, InventoryProperties properties,
                            com.marianciuc.nexifly.inventory.catalog.CategoryTree categoryTree) {
        this.outbox = outbox;
        this.topic = properties.topics().events();
        this.categoryTree = categoryTree;
    }

    public void productProposed(ProductProposal p) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("proposalId", p.getId().toString());
        payload.put("proposerCompanyId", p.getProposerCompanyId().toString());
        payload.put("status", p.getStatus());
        payload.put("name", p.getName());
        payload.put("gtin", p.getGtin());
        payload.put("brand", p.getBrand());
        payload.put("categoryId", p.getCategoryId());
        payload.put("matchScore", p.getMatchScore().doubleValue());
        payload.put("masterProductId", str(p.getMasterProductId()));
        payload.put("offerId", str(p.getOfferId()));
        payload.put("submittedAt", p.getSubmittedAt().toString());
        outbox.write("ProductProposal", p.getId(), topic, "ProductProposed", payload);
    }

    /** decision: AUTO_LINKED | PROVISIONAL_CREATED | APPROVED | LINKED | REJECTED. */
    public void proposalDecided(ProductProposal p, String decision) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("proposalId", p.getId().toString());
        payload.put("proposerCompanyId", p.getProposerCompanyId().toString());
        payload.put("decision", decision);
        payload.put("masterProductId", str(p.getResultingMasterId() != null ? p.getResultingMasterId()
                : p.getMasterProductId()));
        payload.put("offerId", str(p.getOfferId()));
        payload.put("reason", p.getRejectReason());
        payload.put("comment", p.getRejectComment());
        outbox.write("ProductProposal", p.getId(), topic, "ProductProposalDecided", payload);
    }

    public void masterUpserted(MasterProduct mp) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("masterProductId", mp.getId().toString());
        payload.put("gtin", mp.getGtin());
        payload.put("name", mp.getName());
        payload.put("categoryId", mp.getCategoryId());
        // rfq matches sellers to tenders by category (leaf name, full path and top-level id).
        var cats = categoryTree.all();
        var path = com.marianciuc.nexifly.inventory.catalog.CategoryTree.path(cats, mp.getCategoryId());
        payload.put("categoryName", path.isEmpty() ? null : path.getLast());
        payload.put("categoryPath", path);
        payload.put("topCategoryId", com.marianciuc.nexifly.inventory.catalog.CategoryTree.topId(cats, mp.getCategoryId()));
        payload.put("brand", mp.getBrand());
        payload.put("status", mp.getStatus().name());
        payload.put("attributes", mp.attributes());
        payload.put("volumeL", mp.getVolumeL() == null ? null : mp.getVolumeL().stripTrailingZeros().toPlainString());
        payload.put("mergedIntoId", str(mp.getMergedIntoId()));
        outbox.write("MasterProduct", mp.getId(), topic, "MasterProductUpserted", payload);
    }

    public void masterMerged(MasterProduct from, MasterProduct to, List<OfferMove> moves) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("fromId", from.getId().toString());
        payload.put("toId", to.getId().toString());
        payload.put("offerMoves", moves);
        outbox.write("MasterProduct", from.getId(), topic, "MasterProductMerged", payload);
    }

    public void offerUpserted(Offer o) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("offerId", o.getId().toString());
        payload.put("sellerCompanyId", o.getSellerCompanyId().toString());
        payload.put("masterProductId", o.getMasterProductId().toString());
        payload.put("sellerSku", o.getSku());
        payload.put("status", o.getStatus().name());
        payload.put("listPriceNet", Dec.money(o.getNetPrice()));
        payload.put("vatRate", DEFAULT_VAT_RATE);
        payload.put("moq", o.getMoq());
        payload.put("orderMultiple", o.getMultiple());
        payload.put("leadTimeDays", o.getLeadTimeDays());
        outbox.write("Offer", o.getId(), topic, "OfferUpserted", payload);
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }
}
