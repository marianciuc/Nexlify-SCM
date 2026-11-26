package com.marianciuc.nexifly.billing.credit;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Buyer credit risk (vault 36 §2): {@code R_b = 30·k_kyb + 25·k_age + 25·k_pay + 20·k_exp} (0–100, higher = riskier).
 * Tiers A ≤ 25 &lt; B ≤ 50 &lt; C ≤ 75 &lt; D; a company younger than 30 days is at best B. Payment window from the
 * tier (R5): 48 / 48 / 24 / 24 h.
 */
public final class BuyerCreditScorer {

    private BuyerCreditScorer() {
    }

    /**
     * @param kybRisk          LOW | MEDIUM | HIGH
     * @param ageDays          days since verification (or registration)
     * @param timeoutCancels   T: orders cancelled for payment timeout in 90 days
     * @param overdueInvoices  O: invoices that went overdue in 90 days
     * @param orders           N: orders in 90 days
     * @param openUnpaidGross  current unpaid exposure
     * @param avgMonthlyPaid   average paid per month over 90 days
     */
    public record Input(String kybRisk, long ageDays, int timeoutCancels, int overdueInvoices, int orders,
                        BigDecimal openUnpaidGross, BigDecimal avgMonthlyPaid) {
    }

    public record Score(BigDecimal score, String tier, int paymentWindowHours, BigDecimal kKyb, BigDecimal kAge,
                        BigDecimal kPay, BigDecimal kExp) {
    }

    public static Score score(Input in) {
        double kKyb = switch (in.kybRisk() == null ? "MEDIUM" : in.kybRisk()) {
            case "LOW" -> 0.0;
            case "HIGH" -> 1.0;
            default -> 0.5;
        };
        double kAge = Math.max(0.0, 1.0 - in.ageDays() / 180.0);
        double kPay = Math.min(1.0, (in.timeoutCancels() + 2.0 * in.overdueInvoices()) / (in.orders() + 1.0));
        double denominator = Math.max(5000.0, 2.0 * in.avgMonthlyPaid().doubleValue());
        double kExp = Math.min(1.0, in.openUnpaidGross().doubleValue() / denominator);
        double r = 30 * kKyb + 25 * kAge + 25 * kPay + 20 * kExp;
        String tier = r <= 25 ? "A" : r <= 50 ? "B" : r <= 75 ? "C" : "D";
        if (in.ageDays() < 30 && "A".equals(tier)) {
            tier = "B";
        }
        int window = "A".equals(tier) || "B".equals(tier) ? 48 : 24;
        return new Score(bd(r), tier, window, bd(kKyb), bd(kAge), bd(kPay), bd(kExp));
    }

    private static BigDecimal bd(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }
}
