package com.marianciuc.nexifly.inventory.sourcing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.BuyerCatalogService;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.OfferTier;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.ProductOffer;

/**
 * {@code GET /api/v1/catalog/master-products/{id}/best-offers?qty=&dropOffLocationId=&requiredBy=} (vault 39 §2.2,
 * note 33 §7): the offers of all sellers of one master product ranked by landed cost ({@link OfferRanking}). Prices
 * and delivery quotes per seller come from the orders facade (buyer agreements, logistic quote / fallback tariff);
 * without orders the catalog tier price is used and {@code deliveryQuoted = false}. Read-only.
 */
@Service
public class BestOffersService {

    public static final String OFFER_QTY_RULE = "OFFER_QTY_RULE";

    /** Money as decimal strings (net), dates ISO. {@code best} = rank 1. */
    public record BestOffer(int rank, ProductOffer offer, String unitPrice, String priceSource, String goodsNet,
                            String deliveryPriceNet, boolean deliveryFallback, String earliestDeliveryDate,
                            String landedUnitPrice, String landedTotal, int available, boolean partial, boolean best) {
    }

    public record ExcludedOffer(String offerId, String sellerId, String reason) {
    }

    public record BestOffers(String masterProductId, int qty, String requiredBy, boolean deliveryQuoted,
                             List<BestOffer> offers, List<ExcludedOffer> excluded) {
    }

    private final BuyerCatalogService catalog;
    private final DeliveryComparison comparison;

    public BestOffersService(BuyerCatalogService catalog, DeliveryComparison comparison) {
        this.catalog = catalog;
        this.comparison = comparison;
    }

    public BestOffers bestOffers(String masterProductId, Integer qtyParam, String dropOffLocationId,
                                 String requiredByParam) {
        int qty = qtyParam == null ? 1 : qtyParam;
        if (qty <= 0) throw new ValidationException("CATALOG_QTY_INVALID", "qty must be positive");
        LocalDate requiredBy = parseDate(requiredByParam);
        MasterProduct product = catalog.product(masterProductId);

        List<ProductOffer> offers = product.offers();
        List<DeliveryComparison.Line> lines = offers.stream().filter(o -> "ACTIVE".equals(o.status()))
                .filter(o -> qtyAllowed(o, qty)).map(o -> new DeliveryComparison.Line(o.id(), qty)).toList();
        Map<String, DeliveryComparison.Quote> quotes = comparison.compare(dropOffLocationId, lines);

        List<OfferRanking.Candidate> candidates = new ArrayList<>();
        for (ProductOffer o : offers) {
            DeliveryComparison.Quote q = quotes.get(o.id());
            String error = !qtyAllowed(o, qty) ? OFFER_QTY_RULE : q == null ? null : q.error();
            BigDecimal unit = q != null && q.unitPriceNet() != null ? q.unitPriceNet() : tierPrice(o.tiers(), qty);
            String source = q != null && q.priceSource() != null ? q.priceSource() : o.priceSource();
            LocalDate eta = q != null && q.earliestDeliveryDate() != null ? q.earliestDeliveryDate()
                    : o.deliveryFrom() == null ? null : LocalDate.parse(o.deliveryFrom());
            candidates.add(new OfferRanking.Candidate(o, unit, source, q == null ? null : q.deliveryPriceNet(),
                    q != null && q.fallback(), eta, error));
        }
        OfferRanking.Result result = OfferRanking.rank(candidates, qty, requiredBy);
        List<BestOffer> ranked = result.ranked().stream().map(r -> new BestOffer(r.rank(), r.candidate().offer(),
                money(r.candidate().unitPrice()), r.candidate().priceSource(), money(r.goodsNet()),
                money(r.candidate().deliveryNet()), r.candidate().deliveryFallback(),
                r.candidate().eta() == null ? null : r.candidate().eta().toString(), money(r.landedUnit()),
                money(r.landedTotal()), r.candidate().offer().stock(), r.partial(), r.rank() == 1)).toList();
        List<ExcludedOffer> excluded = result.excluded().stream()
                .map(e -> new ExcludedOffer(e.offerId(), e.sellerId(), e.reason())).toList();
        return new BestOffers(product.id(), qty, requiredBy == null ? null : requiredBy.toString(), !quotes.isEmpty(),
                ranked, excluded);
    }

    /** OFFER_QTY_RULE: at least MOQ and on the grid {@code moq + k × step}. */
    static boolean qtyAllowed(ProductOffer o, int qty) {
        int step = Math.max(1, o.step());
        return qty >= o.moq() && (qty - o.moq()) % step == 0;
    }

    /** Tier with the highest {@code minQty ≤ qty} (base tier below the first threshold). */
    static BigDecimal tierPrice(List<OfferTier> tiers, int qty) {
        if (tiers == null || tiers.isEmpty()) return null;
        OfferTier match = tiers.getFirst();
        for (OfferTier t : tiers) {
            if (qty >= t.minQty()) match = t;
        }
        return new BigDecimal(match.unitPrice());
    }

    private static LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return LocalDate.parse(raw.length() > 10 ? raw.substring(0, 10) : raw);
        } catch (DateTimeParseException e) {
            throw new ValidationException("CATALOG_DATE_INVALID", "requiredBy is not an ISO date");
        }
    }

    private static String money(BigDecimal v) {
        return v == null ? null : v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
