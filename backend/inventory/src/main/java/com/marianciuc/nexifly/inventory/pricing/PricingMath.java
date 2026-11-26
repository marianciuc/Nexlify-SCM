package com.marianciuc.nexifly.inventory.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Server-side twin of {@code frontend/src/api/catalog/seller-pricing-math.ts} (vault note 35 §3). Same rounding:
 * JavaScript {@code Math.round(x)} = {@code floor(x + 0.5)}, money results with 2 decimals.
 */
public final class PricingMath {

    /** Below this margin a price cannot be saved without an approved override. */
    public static final BigDecimal MIN_MARGIN_PCT = BigDecimal.valueOf(5);
    /** 5–10 % is a warning only. */
    public static final BigDecimal WARN_MARGIN_PCT = BigDecimal.valueOf(10);
    /** Default markup when a seller has no rule (note 35 §3). */
    public static final BigDecimal DEFAULT_MARKUP_PCT = BigDecimal.valueOf(25);
    public static final String DEFAULT_ROUNDING = "0.01";
    public static final Set<String> ROUNDINGS = Set.of("0.01", "0.05", "0.10", "1.00");

    private static final BigDecimal HALF = new BigDecimal("0.5");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private PricingMath() {
    }

    /** Minimal view of a markup rule for {@link #ruleFor}. */
    public interface Rule {
        String scope();

        String target();
    }

    /** JS {@code Math.round}: floor(x + 0.5). */
    static BigDecimal jsRound(BigDecimal x) {
        return x.add(HALF).setScale(0, RoundingMode.FLOOR);
    }

    /** Gross margin (P − C) / P in percent points, one decimal; 0 when P ≤ 0. */
    public static double marginPct(BigDecimal price, BigDecimal cost) {
        if (price == null || cost == null || price.signum() <= 0) {
            return 0;
        }
        BigDecimal permille = price.subtract(cost).multiply(BigDecimal.valueOf(1000)).divide(price, 12, RoundingMode.HALF_UP);
        return jsRound(permille).movePointLeft(1).doubleValue();
    }

    /** Lowest net price that keeps {@code minPct} margin, rounded up to the grosz. */
    public static BigDecimal minPriceFor(BigDecimal cost, BigDecimal minPct) {
        BigDecimal factor = BigDecimal.ONE.subtract(minPct.divide(HUNDRED, 12, RoundingMode.HALF_UP));
        BigDecimal raw = cost.divide(factor, 12, RoundingMode.HALF_UP);
        BigDecimal r4 = jsRound(raw.movePointRight(4));               // Math.round(raw * 10_000)
        BigDecimal grosz = r4.movePointLeft(2).setScale(0, RoundingMode.CEILING); // Math.ceil(r4 / 100)
        return grosz.movePointLeft(2).setScale(2, RoundingMode.UNNECESSARY);
    }

    public static BigDecimal minPriceFor(BigDecimal cost) {
        return minPriceFor(cost, MIN_MARGIN_PCT);
    }

    /** cost × (1 + k), rounded to the nearest {@code rounding} step ("koszt 14,80 → cena 18,50"). */
    public static BigDecimal applyMarkup(BigDecimal cost, BigDecimal markupPct, String rounding) {
        BigDecimal step = new BigDecimal(rounding);
        BigDecimal raw = cost.multiply(BigDecimal.ONE.add(markupPct.divide(HUNDRED, 12, RoundingMode.HALF_UP)));
        BigDecimal r = jsRound(raw.movePointRight(4)).movePointLeft(4);
        BigDecimal steps = jsRound(r.divide(step, 12, RoundingMode.HALF_UP));
        return steps.multiply(step).setScale(2, RoundingMode.HALF_UP);
    }

    /** The rule that applies to an offer: product rule > category prefix rule > default ("all"); list order wins. */
    public static <R extends Rule> R ruleFor(String offerId, String category, List<R> rules) {
        for (R r : rules) {
            if ("product".equals(r.scope()) && offerId.equals(r.target())) {
                return r;
            }
        }
        for (R r : rules) {
            if ("category".equals(r.scope()) && r.target() != null && !r.target().isEmpty()
                    && category != null && category.startsWith(r.target())) {
                return r;
            }
        }
        for (R r : rules) {
            if ("all".equals(r.scope())) {
                return r;
            }
        }
        return null;
    }

    /** ACTIVE | SCHEDULED | ENDED. */
    public static String contractStatus(LocalDate validFrom, LocalDate validTo, boolean ended, LocalDate today) {
        if (ended || validTo.isBefore(today)) {
            return "ENDED";
        }
        if (validFrom.isAfter(today)) {
            return "SCHEDULED";
        }
        return "ACTIVE";
    }

    /** ACTIVE | DRAFT | EXPIRED. */
    public static String priceListStatus(LocalDate validTo, boolean draft, LocalDate today) {
        if (draft) {
            return "DRAFT";
        }
        if (validTo != null && validTo.isBefore(today)) {
            return "EXPIRED";
        }
        return "ACTIVE";
    }

    public static boolean belowMinimum(BigDecimal price, BigDecimal cost) {
        return BigDecimal.valueOf(marginPct(price, cost)).compareTo(MIN_MARGIN_PCT) < 0;
    }
}
