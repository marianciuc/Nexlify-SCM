package com.marianciuc.nexifly.inventory.sourcing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.ProductOffer;

/**
 * Offer ranking of one master product across sellers (vault 39 §2.2, T-SRC-03):
 * {@code landed_unit = (unit_price(qty) × qty + P_delivery) / qty}, the delivery being the seller's quote for this
 * offer alone. Filters: sellers with {@code S_s < 40} are excluded (note 36 §3), {@code ETA ≤ requiredBy}, the offer
 * must be orderable in {@code qty}; an offer with {@code available < qty} stays in the ranking as {@code partial}
 * (after the complete ones). Order: complete before partial, then landed unit price, then ETA, then seller score.
 * Pure: inputs come from the catalog and the orders offer-comparison facade.
 */
public final class OfferRanking {

    /** Note 39 §2.2: sellers below this reliability score are not ranked. */
    public static final int MIN_SELLER_SCORE = 40;

    public static final String LOW_RELIABILITY = "LOW_RELIABILITY";
    public static final String DATE_UNREACHABLE = "DATE_UNREACHABLE";
    public static final String OFFER_UNAVAILABLE = "OFFER_UNAVAILABLE";

    /**
     * @param deliveryNet delivery quote for this offer alone ({@code null} = not quoted, landed = goods only)
     * @param eta         earliest delivery date (quote, else the offer's {@code deliveryFrom})
     * @param error       domain code when the offer cannot be ordered in this quantity ({@code OFFER_QTY_RULE} …)
     */
    public record Candidate(ProductOffer offer, BigDecimal unitPrice, String priceSource, BigDecimal deliveryNet,
                            boolean deliveryFallback, LocalDate eta, String error) {
    }

    public record Ranked(int rank, Candidate candidate, BigDecimal goodsNet, BigDecimal landedTotal,
                         BigDecimal landedUnit, boolean partial) {
    }

    public record Excluded(String offerId, String sellerId, String reason) {
    }

    public record Result(List<Ranked> ranked, List<Excluded> excluded) {
    }

    public static Result rank(List<Candidate> candidates, int qty, LocalDate requiredBy) {
        if (qty <= 0) throw new IllegalArgumentException("qty must be positive");
        BigDecimal q = BigDecimal.valueOf(qty);
        List<Excluded> excluded = new ArrayList<>();
        List<Ranked> kept = new ArrayList<>();
        for (Candidate c : candidates) {
            ProductOffer o = c.offer();
            String reason = c.error() != null ? c.error()
                    : !"ACTIVE".equals(o.status()) ? OFFER_UNAVAILABLE
                    : o.seller().score() < MIN_SELLER_SCORE ? LOW_RELIABILITY
                    : requiredBy != null && c.eta() != null && c.eta().isAfter(requiredBy) ? DATE_UNREACHABLE
                    : null;
            if (reason != null || c.unitPrice() == null) {
                excluded.add(new Excluded(o.id(), o.seller().id(), reason == null ? OFFER_UNAVAILABLE : reason));
                continue;
            }
            BigDecimal goods = c.unitPrice().multiply(q).setScale(2, RoundingMode.HALF_UP);
            BigDecimal total = goods.add(c.deliveryNet() == null ? BigDecimal.ZERO : c.deliveryNet())
                    .setScale(2, RoundingMode.HALF_UP);
            kept.add(new Ranked(0, c, goods, total, total.divide(q, 2, RoundingMode.HALF_UP), o.stock() < qty));
        }
        kept.sort(Comparator.comparing(Ranked::partial)
                .thenComparing(Ranked::landedUnit)
                .thenComparing(r -> r.candidate().eta(), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(r -> -r.candidate().offer().seller().score()));
        List<Ranked> ranked = new ArrayList<>();
        for (Ranked r : kept) {
            ranked.add(new Ranked(ranked.size() + 1, r.candidate(), r.goodsNet(), r.landedTotal(), r.landedUnit(),
                    r.partial()));
        }
        return new Result(List.copyOf(ranked), List.copyOf(excluded));
    }

    private OfferRanking() {
    }
}
