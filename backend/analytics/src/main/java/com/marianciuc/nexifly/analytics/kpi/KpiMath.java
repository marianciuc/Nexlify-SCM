package com.marianciuc.nexifly.analytics.kpi;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure KPI formulas (note 13 §3, note 35 §8, note 36 §2-3). No constants are returned without data: every
 * ratio over an empty sample is {@code null} (ADR-018, T-AN-06).
 */
public final class KpiMath {

    /** S_s weights (note 36 §3); readyOnTime is folded into the OTIF component of the scorecard (60 = 50 + 10). */
    public static final double W_OTIF = 50, W_CANCEL = 20, W_DISPUTE = 20, W_READY = 10;
    /** Fewer orders in the 90-day window → NEW badge, no published score (note 36 §3). */
    public static final int MIN_ORDERS_FOR_SCORE = 5;
    /** Neutral value used in rankings for NEW sellers. */
    public static final double NEW_SELLER_NEUTRAL = 70;

    private KpiMath() {
    }

    /** Share of {@code hits} in {@code total}, or null for an empty sample. */
    public static Double ratio(long hits, long total) {
        return total <= 0 ? null : (double) hits / total;
    }

    /** Relative change in percent, null when the base is zero/absent. */
    public static Double deltaPct(BigDecimal current, BigDecimal previous) {
        if (current == null || previous == null || previous.signum() == 0) {
            return null;
        }
        return round1(current.subtract(previous).multiply(BigDecimal.valueOf(100))
                .divide(previous.abs(), 6, RoundingMode.HALF_UP).doubleValue());
    }

    public static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    public static double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    public static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    public static String moneyText(BigDecimal value) {
        return money(value).toPlainString();
    }

    public static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    // ------------------------------------------------------------------------------------- ABC / XYZ

    public enum Abc { A, B, C }

    public enum Xyz { X, Y, Z }

    /**
     * ABC by cumulative revenue share (note 13 §3.2): an item is A while the cumulative share before it is below
     * 80 %, B below 95 %, else C. {@code revenues} must be sorted descending.
     */
    public static List<Abc> abc(List<BigDecimal> revenuesDesc) {
        BigDecimal total = revenuesDesc.stream().map(KpiMath::nz).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<Abc> result = new ArrayList<>(revenuesDesc.size());
        BigDecimal cumulative = BigDecimal.ZERO;
        for (BigDecimal revenue : revenuesDesc) {
            double before = total.signum() == 0 ? 1.0
                    : cumulative.divide(total, 6, RoundingMode.HALF_UP).doubleValue();
            result.add(before < 0.80 ? Abc.A : before < 0.95 ? Abc.B : Abc.C);
            cumulative = cumulative.add(nz(revenue));
        }
        return result;
    }

    /** Coefficient of variation (population stdev / mean); null when the mean is zero. */
    public static Double coefficientOfVariation(double[] series) {
        if (series.length == 0) {
            return null;
        }
        double mean = 0;
        for (double v : series) {
            mean += v;
        }
        mean /= series.length;
        if (mean == 0) {
            return null;
        }
        double var = 0;
        for (double v : series) {
            var += (v - mean) * (v - mean);
        }
        return Math.sqrt(var / series.length) / mean;
    }

    /** XYZ: CV ≤ 0.25 X, ≤ 0.5 Y, else Z (note 13 §3.2). */
    public static Xyz xyz(Double cv) {
        if (cv == null || cv > 0.5) {
            return Xyz.Z;
        }
        return cv <= 0.25 ? Xyz.X : Xyz.Y;
    }

    // ------------------------------------------------------------------------------------- seller S_s

    /**
     * {@code S_s = 50·OTIF + 20·(1 − cancelRate) + 20·(1 − disputeRate) + 10·readyOnTime} (note 36 §3), 0–100.
     * Missing OTIF/readyOnTime samples count as 1 (no evidence of failure); callers decide NEW status separately.
     */
    public static double sellerScore(Double otif, double cancelRate, double disputeRate, Double readyOnTime) {
        double o = otif == null ? 1.0 : otif;
        double r = readyOnTime == null ? 1.0 : readyOnTime;
        return round1(W_OTIF * o + W_CANCEL * (1 - cancelRate) + W_DISPUTE * (1 - disputeRate) + W_READY * r);
    }

    // ------------------------------------------------------------------------------------- buyer R_b

    public record BuyerRisk(double kKyb, double kAge, double kPay, double kExp, double score, String tier) {
    }

    /**
     * {@code R_b = 30·k_kyb + 25·k_age + 25·k_pay + 20·k_exp} (note 36 §2). Tiers A ≤ 25, B ≤ 50, C ≤ 75, D; a
     * company younger than 30 days cannot be better than B.
     *
     * @param kyb             LOW | MEDIUM | HIGH
     * @param ageDays         days since verification (registration when not verified)
     * @param paymentTimeouts cancellations with reason PAYMENT_TIMEOUT in 90 days (T)
     * @param overdueInvoices overdue invoices in 90 days (O)
     * @param orders          orders in 90 days (N)
     * @param openUnpaidGross current unpaid balance of open invoices
     * @param avgMonthlyPaid  average monthly paid amount over 90 days
     */
    public static BuyerRisk buyerRisk(String kyb, long ageDays, long paymentTimeouts, long overdueInvoices, long orders,
                                      BigDecimal openUnpaidGross, BigDecimal avgMonthlyPaid) {
        double kKyb = switch (kyb == null ? "MEDIUM" : kyb) {
            case "LOW" -> 0.0;
            case "HIGH" -> 1.0;
            default -> 0.5;
        };
        double kAge = Math.max(0.0, 1.0 - ageDays / 180.0);
        double kPay = Math.min(1.0, (paymentTimeouts + 2.0 * overdueInvoices) / (orders + 1.0));
        double base = Math.max(5000.0, 2.0 * nz(avgMonthlyPaid).doubleValue());
        double kExp = Math.min(1.0, nz(openUnpaidGross).doubleValue() / base);
        double score = Math.round((30 * kKyb + 25 * kAge + 25 * kPay + 20 * kExp) * 100.0) / 100.0;
        String tier = score <= 25 ? "A" : score <= 50 ? "B" : score <= 75 ? "C" : "D";
        if (ageDays < 30 && "A".equals(tier)) {
            tier = "B";
        }
        return new BuyerRisk(kKyb, kAge, kPay, kExp, score, tier);
    }
}
