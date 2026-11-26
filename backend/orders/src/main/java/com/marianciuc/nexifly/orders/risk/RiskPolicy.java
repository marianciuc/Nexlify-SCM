package com.marianciuc.nexifly.orders.risk;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * RiskPolicy R1–R8 (vault note 36 §4). Pure function: evaluated at checkout (T1) and again when a held order is
 * approved (T3). Parameters per tier A/B/C/D.
 */
public final class RiskPolicy {

    public enum Decision { ALLOW, MANUAL_REVIEW, REJECT }

    /** Buyer projection snapshot ({@code company_risk}); every field may be null (→ R8). */
    public record BuyerRisk(String tier, Integer score, Integer ageDays, Instant computedAt) {
    }

    public record Result(Decision decision, String effectiveTier, List<String> rules, int paymentWindowHours,
                         List<String> warnings) {
    }

    static final Map<String, BigDecimal> GROSS_CEILING = Map.of(
            "A", new BigDecimal("100000"), "B", new BigDecimal("40000"),
            "C", new BigDecimal("15000"), "D", new BigDecimal("5000"));
    static final Map<String, Integer> MAX_UNPAID = Map.of("A", 10, "B", 5, "C", 3, "D", 1);
    static final Map<String, Integer> PAYMENT_WINDOW_H = Map.of("A", 48, "B", 48, "C", 24, "D", 24);
    static final int NEW_COMPANY_DAYS = 30;
    static final BigDecimal NEW_COMPANY_LIMIT = new BigDecimal("10000");
    static final Duration PROJECTION_MAX_AGE = Duration.ofHours(48);
    static final int SELLER_LOW_RELIABILITY = 40;

    private RiskPolicy() {
    }

    /**
     * @param unpaidOrders buyer orders currently in AWAITING_PAYMENT / PAYMENT_FAILED
     * @param sellerScore  seller reliability 0–100, null when unknown
     */
    public static Result evaluate(BuyerRisk buyer, long unpaidOrders, BigDecimal orderGross, Integer sellerScore,
                                  Instant now) {
        List<String> rules = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        String tier = buyer == null ? null : buyer.tier();
        boolean stale = buyer == null || tier == null || buyer.computedAt() == null
                || buyer.computedAt().isBefore(now.minus(PROJECTION_MAX_AGE));
        if (stale) {
            tier = "C"; // R8: safe default
            rules.add("R8");
        }
        int window = PAYMENT_WINDOW_H.get(tier); // R5

        // R4 is the only hard reject
        if (unpaidOrders >= MAX_UNPAID.get(tier)) {
            return new Result(Decision.REJECT, tier, List.of("R4"), window, warnings);
        }
        List<String> review = new ArrayList<>();
        if ("D".equals(tier)) review.add("R1");
        if (orderGross.compareTo(GROSS_CEILING.get(tier)) > 0) review.add("R2");
        if (buyer != null && buyer.ageDays() != null && buyer.ageDays() < NEW_COMPANY_DAYS
                && orderGross.compareTo(NEW_COMPANY_LIMIT) > 0) {
            review.add("R3");
        }
        if (sellerScore != null && sellerScore > 0 && sellerScore < SELLER_LOW_RELIABILITY) {
            warnings.add("SELLER_LOW_RELIABILITY"); // R6
        }
        if (!review.isEmpty()) {
            List<String> all = new ArrayList<>(review);
            all.addAll(rules);
            return new Result(Decision.MANUAL_REVIEW, tier, all, window, warnings);
        }
        return new Result(Decision.ALLOW, tier, rules, window, warnings);
    }
}
