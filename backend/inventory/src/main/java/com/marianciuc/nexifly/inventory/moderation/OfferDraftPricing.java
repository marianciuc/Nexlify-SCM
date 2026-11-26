package com.marianciuc.nexifly.inventory.moderation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferViews;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.JsonText;

/**
 * Server-side price of a wizard draft (SCR-209): manual net price or rule {@code unitCost × (1 + markupPct/100)},
 * tiers normalised (first tier = base price, minQty strictly ascending, prices non-increasing) and the 5 % margin
 * floor ({@code 422 MARGIN_BELOW_MIN}, detail = JSON array of MarginViolation, {@code seller-pricing-math.ts}).
 */
public final class OfferDraftPricing {

    public static final BigDecimal MIN_MARGIN_PCT = BigDecimal.valueOf(5);

    public record Priced(BigDecimal netPrice, BigDecimal unitCost, String priceSource, String priceMode,
                         List<Offer.Tier> tiers) {
    }

    private OfferDraftPricing() {
    }

    public static Priced price(SellerDtos.DraftPrice price) {
        if (price == null) {
            throw new ValidationException("INVENTORY_INVALID_AMOUNT", "price is required");
        }
        boolean rule = "rule".equalsIgnoreCase(price.mode());
        BigDecimal cost = Dec.parseOrNull(price.unitCost());
        cost = cost == null ? BigDecimal.ZERO : cost;
        if (cost.signum() < 0) {
            throw new ValidationException("INVENTORY_INVALID_AMOUNT", "unitCost must not be negative");
        }
        BigDecimal net;
        if (rule) {
            BigDecimal markup = Dec.parse(price.markupPct(), "markupPct");
            net = cost.multiply(BigDecimal.ONE.add(markup.divide(Dec.HUNDRED, 8, RoundingMode.HALF_UP)));
        } else {
            net = Dec.parse(price.netPrice(), "netPrice");
        }
        net = net.setScale(2, RoundingMode.HALF_UP);
        if (net.signum() <= 0) {
            throw new ValidationException("INVENTORY_INVALID_AMOUNT", "net price must be positive");
        }
        List<Offer.Tier> tiers = tiers(price.tiers(), net);
        return new Priced(net, cost, rule ? "MARKUP_RULE" : "MANUAL", rule ? "rule" : "manual", tiers);
    }

    static List<Offer.Tier> tiers(List<SellerDtos.PriceTierValue> raw, BigDecimal net) {
        List<Offer.Tier> tiers = new ArrayList<>();
        if (raw != null) {
            for (SellerDtos.PriceTierValue t : raw.stream().filter(Objects::nonNull).toList()) {
                BigDecimal p = Dec.parse(t.unitPrice(), "tiers.unitPrice").setScale(2, RoundingMode.HALF_UP);
                if (t.minQty() < 1 || p.signum() <= 0) {
                    throw new ValidationException("TIERS_NOT_MONOTONIC", "tier minQty ≥ 1 and price > 0 required");
                }
                tiers.add(new Offer.Tier(t.minQty(), p));
            }
        }
        tiers.sort(Comparator.comparingInt(Offer.Tier::minQty));
        if (tiers.isEmpty() || tiers.getFirst().minQty() > 1) {
            tiers.addFirst(new Offer.Tier(1, net));
        } else {
            tiers.set(0, new Offer.Tier(1, net));
        }
        for (int i = 1; i < tiers.size(); i++) {
            Offer.Tier prev = tiers.get(i - 1);
            Offer.Tier cur = tiers.get(i);
            if (cur.minQty() <= prev.minQty() || cur.unitPrice().compareTo(prev.unitPrice()) > 0) {
                throw new ValidationException("TIERS_NOT_MONOTONIC",
                        "tiers must have ascending minQty and non-increasing prices");
            }
        }
        return tiers;
    }

    /** 422 MARGIN_BELOW_MIN when the lowest tier price leaves less than 5 % margin (cost known). */
    public static void checkMargin(String offerId, String productName, Priced priced) {
        if (priced.unitCost().signum() <= 0) {
            return;
        }
        BigDecimal lowest = priced.tiers().stream().map(Offer.Tier::unitPrice).min(Comparator.naturalOrder())
                .orElse(priced.netPrice());
        double margin = OfferViews.marginPct(lowest, priced.unitCost());
        if (BigDecimal.valueOf(margin).compareTo(MIN_MARGIN_PCT) < 0) {
            Map<String, Object> violation = new LinkedHashMap<>();
            violation.put("offerId", offerId);
            violation.put("productName", productName);
            violation.put("marginPct", margin);
            violation.put("minPrice", minPrice(priced.unitCost()));
            throw new ValidationException("MARGIN_BELOW_MIN", JsonText.write(List.of(violation)));
        }
    }

    /** Lowest price keeping 5 % margin, rounded up to the grosz ({@code seller-pricing-math.ts#minPriceFor}). */
    public static String minPrice(BigDecimal cost) {
        BigDecimal raw = cost.divide(BigDecimal.ONE.subtract(MIN_MARGIN_PCT.divide(Dec.HUNDRED)), 4,
                RoundingMode.HALF_UP);
        return raw.setScale(2, RoundingMode.CEILING).toPlainString();
    }
}
