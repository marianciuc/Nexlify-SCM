package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.rfq.domain.Award;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Cents;
import com.marianciuc.nexifly.rfq.domain.Counter;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Events on {@code rfq-events} (note 23 §8, contract {@code docs/contracts/events/rfq-events.md}). Written only
 * through the outbox in the business transaction; key = rfqId, tenant = the buyer company.
 */
@Component
public class RfqEvents {

    public static final String TOPIC = "rfq-events";
    static final String AGGREGATE = "Rfq";
    static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");

    private final OutboxWriter outbox;

    public RfqEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    /** {@code matchedSellerIds}: CATEGORIES tenders — sellers matched by category, not on the invitation list. */
    void published(Rfq rfq, List<UUID> matchedSellerIds) {
        Map<String, Object> p = base(rfq);
        p.put("title", rfq.getTitle());
        p.put("deadline", rfq.getDeadline());
        p.put("visibility", rfq.getScope());
        p.put("public", "PUBLIC".equals(rfq.getScope()));
        p.put("targetPriceVisible", rfq.isTargetPriceVisible());
        p.put("invitedSellerIds", rfq.getInvitedSellerIds());
        p.put("matchedSellerIds", matchedSellerIds == null ? List.of() : matchedSellerIds);
        p.put("categories", RfqViews.rfqCategories(rfq));
        p.put("lines", rfq.getLines().stream().map(l -> {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("lineId", l.getId());
            line.put("type", l.descriptive() ? "FREE_TEXT" : "CATALOG");
            line.put("masterProductId", l.getMasterProductId());
            line.put("category", l.getCategory());
            line.put("name", l.getName());
            line.put("qty", l.getQuantity());
            line.put("uom", l.getUnit());
            line.put("requiredBy", rfq.getDeliveryBy() == null ? null
                    : rfq.getDeliveryBy().atZone(WARSAW).toLocalDate().toString());
            line.put("targetUnitPriceNet", rfq.isTargetPriceVisible() ? money(l.getTargetPrice(), rfq) : null);
            return line;
        }).toList());
        write(rfq, "RfqPublished", 1, p);
    }

    void bidSubmitted(Rfq rfq, Bid bid, long goodsNet) {
        Map<String, Object> p = base(rfq);
        p.put("bidId", bid.getId());
        p.put("sellerCompanyId", bid.getSellerCompanyId());
        p.put("revision", bid.getRevision());
        p.put("linesCovered", bid.offeredLines().size());
        p.put("goodsNet", money(Cents.str(goodsNet), rfq));
        p.put("totalNet", money(Cents.str(goodsNet), rfq));
        write(rfq, "BidSubmitted", 1, p);
    }

    void bidWithdrawn(Rfq rfq, Bid bid) {
        Map<String, Object> p = base(rfq);
        p.put("bidId", bid.getId());
        p.put("sellerCompanyId", bid.getSellerCompanyId());
        write(rfq, "BidWithdrawn", 1, p);
    }

    void counterSent(Rfq rfq, Counter c) {
        Map<String, Object> p = base(rfq);
        p.put("counterId", c.getId());
        p.put("bidId", c.getBidId());
        p.put("sellerCompanyId", c.getSellerCompanyId());
        p.put("expiresAt", c.getDueAt());
        p.put("lines", c.getLines().stream().map(l -> Map.of("rfqLineId", l.rfqLineId(),
                "requestedUnitPriceNet", money(l.buyerPrice(), rfq))).toList());
        write(rfq, "CounterOfferSent", 1, p);
    }

    void counterAnswered(Rfq rfq, Counter c, String decision, Integer newRevision) {
        Map<String, Object> p = base(rfq);
        p.put("counterId", c.getId());
        p.put("bidId", c.getBidId());
        p.put("sellerCompanyId", c.getSellerCompanyId());
        p.put("decision", decision);
        p.put("newRevision", newRevision);
        write(rfq, "CounterOfferAnswered", 1, p);
    }

    /**
     * {@code RfqAwarded} v2: one event per award (seller × address) → one order in the orders service.
     * {@code notAwardedSellerIds}: sellers who bid but won nothing — filled on the last award of a decision only.
     */
    void awarded(Rfq rfq, Award a, String mode, List<UUID> notAwardedSellerIds) {
        Map<String, Object> p = base(rfq);
        p.put("awardId", a.getId());
        p.put("bidId", a.getBidId());
        p.put("sellerCompanyId", a.getSellerCompanyId());
        p.put("awardedBy", a.getAwardedBy());
        p.put("awardedAt", a.getCreatedAt());
        p.put("mode", mode);
        p.put("notAwardedSellerIds", notAwardedSellerIds == null ? List.of() : notAwardedSellerIds);
        p.put("deliveryLocationId", rfq.getDeliveryLocationId());
        p.put("requiredBy", rfq.getDeliveryBy() == null ? null
                : rfq.getDeliveryBy().atZone(WARSAW).toLocalDate().toString());
        p.put("deliveryWindow", Map.of("from", a.getWindowStart(), "to", a.getWindowEnd()));
        p.put("deliveryQuoteId", null);
        p.put("deliveryPriceNet", money(a.getDeliveryNet(), rfq));
        p.put("goodsNet", money(a.getGoodsNet(), rfq));
        p.put("totalNet", money(a.getGoodsNet(), rfq));
        p.put("lines", a.getLines().stream().map(l -> {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("rfqLineId", l.rfqLineId());
            line.put("offerId", l.offerId());
            line.put("masterProductId", l.masterProductId());
            line.put("productId", l.masterProductId());
            line.put("sku", l.sku());
            line.put("gtin", l.gtin() == null || l.gtin().isBlank() ? null : l.gtin());
            line.put("name", l.productName());
            line.put("unit", l.unit());
            line.put("qty", l.quantity());
            line.put("unitPriceNet", money(l.unitPrice(), rfq));
            line.put("vatRate", 23);
            line.put("lineNet", money(l.lineNet(), rfq));
            line.put("targetUnitPriceNet", money(l.targetPrice(), rfq));
            line.put("priceSource", "RFQ");
            return line;
        }).toList());
        write(rfq, "RfqAwarded", 2, p);
    }

    void closed(Rfq rfq, String reason) {
        closed(rfq, reason, List.of());
    }

    /** {@code reason}: DEADLINE (RfqLifecycleJob) or BUYER (early close); sellers to notify = bidders ∪ invited. */
    void closed(Rfq rfq, String reason, List<UUID> bidderSellerIds) {
        Map<String, Object> p = base(rfq);
        p.put("reason", reason);
        p.put("title", rfq.getTitle());
        p.put("deadline", rfq.getDeadline());
        p.put("closedAt", rfq.getClosedAt());
        p.put("invitedSellerIds", rfq.getInvitedSellerIds());
        p.put("notifiedSellerIds", bidderSellerIds);
        write(rfq, "RfqClosed", 1, p);
    }

    void cancelled(Rfq rfq, List<UUID> rejectedSellerIds) {
        Map<String, Object> p = base(rfq);
        p.put("reason", rfq.getCancel() == null ? null : rfq.getCancel().reason());
        p.put("message", rfq.getCancel() == null ? null : rfq.getCancel().message());
        p.put("notifiedSellerIds", rejectedSellerIds);
        write(rfq, "RfqCancelled", 1, p);
    }

    private static Map<String, Object> base(Rfq rfq) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("rfqId", rfq.getId());
        p.put("rfqNumber", rfq.getNumber());
        p.put("buyerCompanyId", rfq.getBuyerCompanyId());
        return p;
    }

    static Map<String, String> money(String amount, Rfq rfq) {
        String normalized = Cents.normalize(amount);
        return normalized == null ? null : Map.of("amount", normalized, "currency", rfq.getCurrency());
    }

    private void write(Rfq rfq, String type, int version, Map<String, Object> payload) {
        outbox.write(AGGREGATE, rfq.getId(), TOPIC, type, version, rfq.getBuyerCompanyId(), payload);
    }
}
