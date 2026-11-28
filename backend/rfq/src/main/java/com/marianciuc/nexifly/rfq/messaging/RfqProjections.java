package com.marianciuc.nexifly.rfq.messaging;

import com.marianciuc.nexifly.rfq.domain.Award;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import com.marianciuc.nexifly.rfq.store.DirectoryStore;
import com.marianciuc.nexifly.rfq.store.RfqStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Applies consumed events to rfq's state and read models:
 * <ul>
 *   <li>order-events: link awards to their orders ({@code OrderSubmitted{rfqAwardId}} → ORDER_CREATED), follow the
 *       order status, {@code OrderCancelled} before fulfilment → award FAILED and its lines open for a re-award;</li>
 *   <li>inventory-events: master products and seller offers (board matching, substitutes, unit cost);</li>
 *   <li>user-events: company directory (verified / blocked); analytics-events: seller reliability S_s.</li>
 * </ul>
 */
@Slf4j
@Component
public class RfqProjections {

    static final Set<String> TYPES = Set.of("OrderSubmitted", "OrderStatusChanged", "OrderCancelled",
            "OfferUpserted", "MasterProductUpserted", "MasterProductMerged",
            "CompanyRegistered", "CompanyVerified", "CompanyBlocked", "CompanyUnblocked", "CompanyUpdated",
            "SellerReliabilityScored");
    /** Cancellations that re-open the awarded lines (the seller could not deliver). */
    static final Set<String> REAWARD_REASONS = Set.of("OUT_OF_STOCK", "RESERVATION_TIMEOUT", "SELLER", "COMPANY_BLOCKED");

    private final RfqStore store;
    private final DirectoryStore directory;
    private final Clock clock;

    public RfqProjections(RfqStore store, DirectoryStore directory, Clock clock) {
        this.store = store;
        this.directory = directory;
        this.clock = clock;
    }

    public boolean handles(String eventType) {
        return TYPES.contains(eventType);
    }

    public boolean apply(String type, JsonNode p) {
        return switch (type) {
            case "OrderSubmitted" -> orderSubmitted(p);
            case "OrderStatusChanged" -> orderStatusChanged(p);
            case "OrderCancelled" -> orderCancelled(p);
            case "OfferUpserted" -> offerUpserted(p);
            case "MasterProductUpserted" -> productUpserted(p);
            case "MasterProductMerged" -> productMerged(p);
            case "CompanyRegistered", "CompanyVerified", "CompanyUpdated" -> company(p, type);
            case "CompanyBlocked" -> companyBlocked(p, true);
            case "CompanyUnblocked" -> companyBlocked(p, false);
            case "SellerReliabilityScored" -> reliability(p);
            default -> false;
        };
    }

    // ------------------------------------------------------------------ order-events

    private boolean orderSubmitted(JsonNode p) {
        UUID awardId = uuid(p.path("rfqAwardId"));
        UUID orderId = uuid(p.path("orderId"));
        if (awardId == null || orderId == null) {
            return false;
        }
        Optional<Award> found = store.findAwardForUpdate(awardId);
        if (found.isEmpty()) {
            log.warn("OrderSubmitted for unknown award {}", awardId);
            return false;
        }
        Award a = found.get();
        a.setOrderId(orderId);
        a.setOrderNumber(text(p, "orderNumber"));
        if (!Award.FAILED.equals(a.getStatus())) {
            a.setStatus(Award.ORDER_CREATED);
        }
        String risk = text(p, "riskTier");
        a.setRiskReview(a.isRiskReview() || "D".equals(risk));
        store.saveAward(a);
        store.findBid(a.getBidId()).ifPresent(b -> {
            b.setOrderNumber(a.getOrderNumber());
            b.setUpdatedAt(clock.instant());
            store.saveBid(b);
        });
        return true;
    }

    private boolean orderStatusChanged(JsonNode p) {
        UUID orderId = uuid(p.path("orderId"));
        Optional<Award> found = orderId == null ? Optional.empty() : store.findAwardByOrderForUpdate(orderId);
        if (found.isEmpty()) {
            return false;
        }
        Award a = found.get();
        String to = text(p, "to");
        if (to == null) {
            return false;
        }
        a.setOrderStatus(to);
        Instant at = instant(p.path("at"));
        a.getHistory().add(new Award.History(to, at == null ? clock.instant() : at,
                text(p, "reason") == null ? "" : text(p, "reason")));
        if ("SUBMITTED".equals(to) || "RESERVED".equals(to)) {
            a.setRiskReview(false);
        }
        store.saveAward(a);
        return true;
    }

    private boolean orderCancelled(JsonNode p) {
        UUID orderId = uuid(p.path("orderId"));
        UUID awardId = uuid(p.path("rfqAwardId"));
        Optional<Award> found = awardId != null ? store.findAwardForUpdate(awardId)
                : orderId == null ? Optional.empty() : store.findAwardByOrderForUpdate(orderId);
        if (found.isEmpty()) {
            return false;
        }
        Award a = found.get();
        String reason = text(p, "reason");
        a.setCancelReason(reason);
        a.setOrderStatus("OUT_OF_STOCK".equals(reason) ? "CANCELLED_OUT_OF_STOCK" : "CANCELLED");
        a.getHistory().add(new Award.History(a.getOrderStatus(), clock.instant(), reason == null ? "" : reason));
        boolean reopen = reason == null || REAWARD_REASONS.contains(reason);
        if (reopen) {
            a.setStatus(Award.FAILED);
        }
        store.saveAward(a);
        if (reopen) {
            store.findRfqForUpdate(a.getRfqId()).ifPresent(rfq -> reopenLines(rfq, a));
        }
        return true;
    }

    /** The award failed: its lines are open again ("Przydziel ponownie", note 23 §5.3). */
    private void reopenLines(Rfq rfq, Award a) {
        if (rfq.getAward() == null) {
            return;
        }
        Set<String> failed = new HashSet<>(rfq.getAward().getFailedLineIds());
        a.getLines().forEach(l -> failed.add(l.rfqLineId()));
        rfq.getAward().setFailedLineIds(failed.stream().sorted().toList());
        rfq.refreshLineAwards(store.awardsOfRfq(rfq.getId()));
        rfq.setUpdatedAt(clock.instant());
        store.updateRfq(rfq);
        store.findBid(a.getBidId()).ifPresent(b -> {
            boolean other = store.awardsOfRfq(rfq.getId()).stream().anyMatch(x -> x.getBidId().equals(b.getId())
                    && !x.getId().equals(a.getId()) && !Award.FAILED.equals(x.getStatus()));
            if (!other) {
                b.setStatus(Bid.REJECTED);
                b.setUpdatedAt(clock.instant());
                store.saveBid(b);
            }
        });
    }

    // ------------------------------------------------------------------ inventory-events

    private boolean offerUpserted(JsonNode p) {
        UUID offerId = uuid(p.path("offerId"));
        UUID seller = uuid(p.path("sellerCompanyId"));
        if (offerId == null || seller == null) {
            return false;
        }
        directory.upsertOffer(offerId, seller, uuid(p.path("masterProductId")),
                firstText(p, "sellerSku", "sku"), text(p, "status"), decimal(p, "listPriceNet", "netPrice", "price"),
                decimal(p, "unitCost", "unitCostNet"), p.path("leadTimeDays").isNumber() ? p.path("leadTimeDays").asInt() : null,
                moq(p), orderMultiple(p));
        return true;
    }

    /** {@code OfferUpserted.moq} (I11); absent, null or not ≥ 1 → null: the stored MOQ is kept / stays unknown. */
    static Integer moq(JsonNode p) {
        JsonNode n = p.path("moq");
        return n.isIntegralNumber() && n.asInt() >= 1 ? Integer.valueOf(n.asInt()) : null;
    }

    /** {@code OfferUpserted.orderMultiple} (I5); absent, null or not ≥ 1 → null: the stored multiple is kept / unknown. */
    static Integer orderMultiple(JsonNode p) {
        JsonNode n = p.path("orderMultiple");
        return n.isIntegralNumber() && n.asInt() >= 1 ? Integer.valueOf(n.asInt()) : null;
    }

    private boolean productUpserted(JsonNode p) {
        UUID id = uuid(firstNode(p, "masterProductId", "productId", "id"));
        if (id == null) {
            return false;
        }
        directory.upsertProduct(id, firstText(p, "name"), firstText(p, "gtin"),
                firstText(p, "categoryPath", "categoryName", "category", "categoryId"), firstText(p, "unit"),
                firstText(p, "status"));
        return true;
    }

    private boolean productMerged(JsonNode p) {
        UUID from = uuid(firstNode(p, "mergedId", "fromId", "sourceId", "masterProductId"));
        UUID into = uuid(firstNode(p, "mergedIntoId", "intoId", "targetId"));
        if (from == null || into == null) {
            return false;
        }
        directory.mergeProduct(from, into);
        return true;
    }

    // ------------------------------------------------------------------ user-events, analytics-events

    private boolean company(JsonNode p, String type) {
        UUID id = uuid(p.path("companyId"));
        if (id == null) {
            return false;
        }
        Set<String> caps = new HashSet<>();
        p.path("capabilities").forEach(c -> caps.add(c.asString()));
        Boolean buyer = p.has("capabilities") ? caps.contains("BUY") : null;
        Boolean seller = p.has("capabilities") ? caps.contains("SELL") : null;
        Boolean verified = "CompanyVerified".equals(type) ? Boolean.TRUE
                : "CompanyRegistered".equals(type) ? Boolean.FALSE : null;
        directory.upsertCompany(id, firstText(p, "name", "companyName"), firstText(p, "legalName"),
                firstText(p, "city"), firstText(p, "taxId", "nip"), buyer, seller, verified, null);
        return true;
    }

    private boolean companyBlocked(JsonNode p, boolean blocked) {
        UUID id = uuid(p.path("companyId"));
        if (id == null) {
            return false;
        }
        directory.upsertCompany(id, null, null, null, null, null, null, null, blocked);
        return true;
    }

    private boolean reliability(JsonNode p) {
        UUID id = uuid(p.path("companyId"));
        BigDecimal score = decimal(p, "score", "reliability");
        if (id == null || score == null) {
            return false;
        }
        directory.updateReliability(id, score.setScale(1, java.math.RoundingMode.HALF_UP));
        return true;
    }

    // ------------------------------------------------------------------ json helpers

    static UUID uuid(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        try {
            return UUID.fromString(node.asString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static String text(JsonNode p, String field) {
        JsonNode n = p.path(field);
        return n.isNull() || n.isMissingNode() ? null : n.asString();
    }

    /** Text of the first present field; an array (e.g. {@code MasterProductUpserted.categoryPath[]}) is joined. */
    static String firstText(JsonNode p, String... fields) {
        JsonNode n = firstNode(p, fields);
        if (n == null) {
            return null;
        }
        if (n.isArray()) {
            java.util.List<String> parts = new java.util.ArrayList<>();
            n.forEach(e -> {
                if (e.isValueNode() && !e.isNull()) {
                    parts.add(e.asString());
                }
            });
            return parts.isEmpty() ? null : String.join(" › ", parts);
        }
        return n.isValueNode() ? n.asString() : null;
    }

    static JsonNode firstNode(JsonNode p, String... fields) {
        for (String f : fields) {
            JsonNode n = p.path(f);
            if (!n.isNull() && !n.isMissingNode() && !(n.isString() && n.asString().isBlank())) {
                return n;
            }
        }
        return null;
    }

    static BigDecimal decimal(JsonNode p, String... fields) {
        JsonNode n = firstNode(p, fields);
        if (n == null) {
            return null;
        }
        if (n.isObject()) {
            n = n.path("amount");
        }
        if (n.isNumber()) {
            return n.decimalValue();
        }
        try {
            return new BigDecimal(n.asString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Instant instant(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) {
            return null;
        }
        try {
            return Instant.parse(n.asString());
        } catch (RuntimeException e) {
            return null;
        }
    }
}
