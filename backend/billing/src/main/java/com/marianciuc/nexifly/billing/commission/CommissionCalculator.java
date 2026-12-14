package com.marianciuc.nexifly.billing.commission;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import com.marianciuc.nexifly.billing.common.Amounts;

/**
 * Platform commission (vault 35 §4, ADR-028): per line {@code net × rate}, rate = category override (2–5 %) or the
 * base 3 %; base = goods net after agreed prices (delivery is not commissioned); at least 1.00 PLN per order with
 * goods. Corrections reduce the commission proportionally to the corrected net.
 */
public final class CommissionCalculator {

    private CommissionCalculator() {
    }

    public record Line(BigDecimal net, BigDecimal ratePct) {
    }

    public record Result(BigDecimal goodsNet, BigDecimal commission, BigDecimal effectiveRatePct) {
    }

    public static Result forOrder(List<Line> lines, BigDecimal defaultRatePct, BigDecimal minPerOrder) {
        BigDecimal goodsNet = Amounts.ZERO;
        BigDecimal commission = Amounts.ZERO;
        for (Line line : lines) {
            BigDecimal rate = line.ratePct() == null ? defaultRatePct : line.ratePct();
            goodsNet = goodsNet.add(Amounts.scale(line.net()));
            commission = commission.add(Amounts.percentOf(line.net(), rate));
        }
        if (goodsNet.signum() <= 0) {
            return new Result(Amounts.scale(goodsNet), Amounts.ZERO, defaultRatePct);
        }
        if (commission.compareTo(minPerOrder) < 0) {
            commission = Amounts.scale(minPerOrder);
        }
        return new Result(Amounts.scale(goodsNet), Amounts.scale(commission), effectiveRate(commission, goodsNet));
    }

    /** Commission share of a correction (negative net → negative commission), at the order's effective rate. */
    public static BigDecimal forCorrection(BigDecimal correctionNet, BigDecimal effectiveRatePct) {
        return Amounts.percentOf(correctionNet, effectiveRatePct);
    }

    /** Commission share of one payment on an invoice: {@code commissionNet × payment / gross}, rounded to grosze. */
    public static BigDecimal shareOfPayment(BigDecimal commissionNet, BigDecimal invoiceGross, BigDecimal payment) {
        if (commissionNet == null || invoiceGross == null || invoiceGross.signum() <= 0) {
            return Amounts.ZERO;
        }
        return commissionNet.multiply(payment).divide(invoiceGross, 2, RoundingMode.HALF_UP);
    }

    public static BigDecimal effectiveRate(BigDecimal commission, BigDecimal goodsNet) {
        if (goodsNet.signum() == 0) {
            return Amounts.ZERO;
        }
        return commission.multiply(Amounts.HUNDRED).divide(goodsNet, 2, RoundingMode.HALF_UP);
    }
}
