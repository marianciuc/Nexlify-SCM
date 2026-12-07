package com.marianciuc.nexifly.inventory.trade.price;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** The price order of design 5.3 as a pure function: individual price, price list, base price, manual. */
final class PriceResolver {

    static final String INDIVIDUAL = "INDIVIDUAL";
    static final String PRICE_LIST = "PRICE_LIST";
    static final String BASE = "BASE";
    static final String MANUAL = "MANUAL";

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private PriceResolver() {
    }

    /** A price step per base unit; null dates are open. */
    record Tier(int minQty, BigDecimal netPrice, LocalDate validFrom, LocalDate validTo) {
    }

    /**
     * {@code individual} are the counterparty's own tiers of the product; {@code priceList} are the tiers of its price
     * list when that list is active and covers the date (the caller decides), else empty.
     */
    record ResolveInput(LocalDate date, int baseQuantity, BigDecimal discountPct, List<Tier> individual,
                        List<Tier> priceList, BigDecimal basePrice) {
    }

    /** {@code unitNetPrice} per base unit, scale 4, null for MANUAL. */
    record Resolved(BigDecimal unitNetPrice, String priceSource, BigDecimal discountPct) {
    }

    static Resolved resolve(ResolveInput in) {
        BigDecimal discount = in.discountPct() == null ? BigDecimal.ZERO : in.discountPct();
        Optional<Tier> own = pick(in.individual(), in);
        if (own.isPresent()) {
            return new Resolved(own.get().netPrice().setScale(4, RoundingMode.HALF_EVEN), INDIVIDUAL, BigDecimal.ZERO);
        }
        Optional<Tier> listed = pick(in.priceList(), in);
        if (listed.isPresent()) {
            return new Resolved(discounted(listed.get().netPrice(), discount), PRICE_LIST, discount);
        }
        if (in.basePrice() != null) {
            return new Resolved(discounted(in.basePrice(), discount), BASE, discount);
        }
        return new Resolved(null, MANUAL, discount);
    }

    private static Optional<Tier> pick(List<Tier> tiers, ResolveInput in) {
        if (tiers == null) {
            return Optional.empty();
        }
        return tiers.stream()
                .filter(t -> t.minQty() <= in.baseQuantity())
                .filter(t -> t.validFrom() == null || !t.validFrom().isAfter(in.date()))
                .filter(t -> t.validTo() == null || !t.validTo().isBefore(in.date()))
                .max(Comparator.comparingInt(Tier::minQty)
                        .thenComparing(Tier::validFrom, Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    private static BigDecimal discounted(BigDecimal price, BigDecimal discountPct) {
        BigDecimal factor = BigDecimal.ONE.subtract(discountPct.divide(HUNDRED));
        return price.multiply(factor).setScale(4, RoundingMode.HALF_EVEN);
    }
}
