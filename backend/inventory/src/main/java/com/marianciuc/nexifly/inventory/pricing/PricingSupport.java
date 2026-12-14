package com.marianciuc.nexifly.inventory.pricing;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.catalog.Category;
import com.marianciuc.nexifly.inventory.catalog.CategoryTree;
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductRepository;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferPriceHistory;
import com.marianciuc.nexifly.inventory.catalog.OfferPriceHistoryRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;
import org.springframework.stereotype.Component;

/** Shared pieces of the pricing services: tenant-scoped offer lookup, margin checks, price writes and events. */
@Component
public class PricingSupport {

    /** Product name + category label ("Chemia profesjonalna › Środki czyszczące") of an offer. */
    public record OfferInfo(String productName, String category) {
        static final OfferInfo UNKNOWN = new OfferInfo("", "");
    }

    public record OfferUpserted(String offerId, String masterProductId, String sellerCompanyId, String status,
                                String netPrice, List<Map<String, Object>> tiers, int moq, int orderMultiple) {
    }

    private final OfferRepository offers;
    private final OfferPriceHistoryRepository priceHistory;
    private final MasterProductRepository masterProducts;
    private final CategoryTree categoryTree;
    private final OutboxWriter outbox;
    private final InventoryProperties properties;
    private final Clock clock;

    public PricingSupport(OfferRepository offers, OfferPriceHistoryRepository priceHistory,
                          MasterProductRepository masterProducts, CategoryTree categoryTree, OutboxWriter outbox,
                          InventoryProperties properties, Clock clock) {
        this.offers = offers;
        this.priceHistory = priceHistory;
        this.masterProducts = masterProducts;
        this.categoryTree = categoryTree;
        this.outbox = outbox;
        this.properties = properties;
        this.clock = clock;
    }

    public Instant now() {
        return clock.instant();
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(NexlifyTime.ZONE));
    }

    /** Offer of the caller's company; foreign or missing → 404. */
    public Offer ownOffer(String rawId) {
        return offers.findByIdAndSellerCompanyId(Ids.uuid(rawId), Caller.companyId())
                .orElseThrow(() -> new NotFoundException("Offer not found"));
    }

    /** Offer of the caller's company referenced in a body (unknown → 422 PRICING_UNKNOWN_OFFER). */
    public Offer ownOfferRef(String rawId) {
        UUID id = Ids.uuidOrNull(rawId);
        return (id == null ? java.util.Optional.<Offer>empty() : offers.findByIdAndSellerCompanyId(id, Caller.companyId()))
                .orElseThrow(() -> new ValidationException("PRICING_UNKNOWN_OFFER", "Unknown offer: " + rawId));
    }

    public Map<UUID, OfferInfo> info(Collection<Offer> list) {
        Map<UUID, MasterProduct> masters = masterProducts.findAllById(list.stream().map(Offer::getMasterProductId)
                .collect(Collectors.toSet())).stream().collect(Collectors.toMap(MasterProduct::getId, m -> m));
        Map<String, Category> cats = categoryTree.all();
        Map<UUID, OfferInfo> result = new HashMap<>();
        for (Offer o : list) {
            MasterProduct mp = masters.get(o.getMasterProductId());
            result.put(o.getId(), mp == null ? OfferInfo.UNKNOWN
                    : new OfferInfo(mp.getName(), CategoryTree.label(cats, mp.getCategoryId())));
        }
        return result;
    }

    public OfferInfo info(Offer offer) {
        return info(List.of(offer)).get(offer.getId());
    }

    // ---------------------------------------------------------------- validation helpers

    public static BigDecimal price(String raw, String field) {
        BigDecimal value = Dec.parse(raw, field);
        if (value.signum() <= 0) {
            throw new ValidationException("INVENTORY_INVALID_AMOUNT", field + " must be positive");
        }
        return value.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    /** Accepts {@code 2026-11-01} or a full ISO instant (first 10 chars). */
    public static LocalDate date(String raw, String field, boolean required) {
        if (raw == null || raw.isBlank()) {
            if (required) {
                throw new ValidationException("PRICING_INVALID_DATE", field + " is required");
            }
            return null;
        }
        try {
            return LocalDate.parse(raw.trim().length() >= 10 ? raw.trim().substring(0, 10) : raw.trim());
        } catch (DateTimeParseException e) {
            throw new ValidationException("PRICING_INVALID_DATE", field + " is not a date: " + raw);
        }
    }

    public static PricingDtos.MarginViolation violation(Offer offer, String productName, BigDecimal price) {
        return new PricingDtos.MarginViolation(offer.getId().toString(), productName,
                PricingMath.marginPct(price, offer.getUnitCost()), Dec.money(PricingMath.minPriceFor(offer.getUnitCost())));
    }

    /** 422 MARGIN_BELOW_MIN whose {@code detail} is the JSON array of violations (seller-pricing-queries.ts#marginViolations). */
    public static ValidationException marginError(List<PricingDtos.MarginViolation> violations) {
        return new ValidationException("MARGIN_BELOW_MIN", JsonText.write(violations));
    }

    /** Below-5 % lines (offer unit cost) for price-list / contract prices. */
    public List<PricingDtos.MarginViolation> violations(Map<Offer, BigDecimal> prices) {
        Map<UUID, OfferInfo> infos = info(prices.keySet());
        List<PricingDtos.MarginViolation> result = new ArrayList<>();
        prices.forEach((offer, p) -> {
            if (PricingMath.belowMinimum(p, offer.getUnitCost())) {
                result.add(violation(offer, infos.getOrDefault(offer.getId(), OfferInfo.UNKNOWN).productName(), p));
            }
        });
        return result;
    }

    // ---------------------------------------------------------------- writes

    /**
     * Sets the base price (first tier) and appends price history; following tiers that are no longer strictly
     * cheaper than the new base are dropped so the tier table stays monotonic.
     */
    public void writeBasePrice(Offer offer, BigDecimal price, String source, String mode, String event) {
        List<Offer.Tier> tiers = new ArrayList<>();
        List<Offer.Tier> current = offer.tiers();
        tiers.add(new Offer.Tier(current.isEmpty() ? 1 : current.getFirst().minQty(), price));
        BigDecimal last = price;
        for (int i = 1; i < current.size(); i++) {
            Offer.Tier t = current.get(i);
            if (t.unitPrice().compareTo(last) < 0) {
                tiers.add(t);
                last = t.unitPrice();
            }
        }
        offer.setNetPrice(price);
        offer.tiers(tiers);
        offer.setPriceSource(source);
        offer.setPriceMode(mode);
        touch(offer, event, price, source);
    }

    /** Persists the offer, appends an {@code OfferPriceHistory} row (when {@code event} != null) and publishes OfferUpserted. */
    public void touch(Offer offer, String event, BigDecimal historyPrice, String source) {
        Instant now = now();
        offer.setUpdatedAt(now);
        offers.save(offer);
        if (event != null) {
            priceHistory.save(new OfferPriceHistory(offer.getId(), now, historyPrice, source, Caller.actor(), event));
        }
        publishOfferUpserted(offer);
    }

    public void publishOfferUpserted(Offer offer) {
        List<Map<String, Object>> tiers = offer.tiers().stream()
                .map(t -> Map.<String, Object>of("minQty", t.minQty(), "unitPrice", Dec.money(t.unitPrice())))
                .toList();
        outbox.write("Offer", offer.getId(), properties.topics().events(), "OfferUpserted",
                new OfferUpserted(offer.getId().toString(), offer.getMasterProductId().toString(),
                        offer.getSellerCompanyId().toString(), offer.getStatus().name(), Dec.money(offer.getNetPrice()),
                        tiers, offer.getMoq(), offer.getMultiple()));
    }

    public void publish(String aggregateType, UUID aggregateId, String eventType, Object payload) {
        outbox.write(aggregateType, aggregateId, properties.topics().events(), eventType, payload);
    }
}
