package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.ValidationException;

/**
 * VAT and totals (T-BIL-01). Line net = qty × unit net price, rounded to grosze. Invoice VAT is computed per rate
 * on the sum of the nets of that rate (art. 106e ust. 1 pkt 13–14 — "suma wartości netto i kwota podatku
 * w podziale na stawki"), so it may differ by a grosz from the sum of per-line VAT, which is display only.
 * Server-side only: client amounts are never trusted.
 */
public final class InvoiceCalculator {

    /** Polish VAT rates (0, 5, 8, 23 %). */
    private static final List<BigDecimal> RATES = List.of(BigDecimal.ZERO, BigDecimal.valueOf(5), BigDecimal.valueOf(8),
            BigDecimal.valueOf(23));

    private InvoiceCalculator() {
    }

    public record LineInput(String sku, String name, BigDecimal quantity, String unit, BigDecimal unitPriceNet,
                            BigDecimal vatRate, String categoryId, BigDecimal commissionRatePct) {
        public LineInput {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(unitPriceNet, "unitPriceNet");
            Objects.requireNonNull(vatRate, "vatRate");
        }
    }

    public record LineResult(LineInput input, BigDecimal net, BigDecimal vat, BigDecimal gross) {
    }

    public record RateTotal(BigDecimal rate, BigDecimal net, BigDecimal vat, BigDecimal gross) {
    }

    public record Totals(List<LineResult> lines, List<RateTotal> byRate, BigDecimal net, BigDecimal vat, BigDecimal gross) {
    }

    public static Totals calculate(List<LineInput> inputs) {
        if (inputs == null || inputs.isEmpty()) {
            throw new ValidationException(ErrorCodes.VALIDATION_FAILED, "Invoice needs at least one line");
        }
        List<LineResult> lines = new ArrayList<>();
        Map<BigDecimal, BigDecimal> netByRate = new TreeMap<>();
        for (LineInput in : inputs) {
            BigDecimal rate = normalizeRate(in.vatRate());
            BigDecimal net = Amounts.scale(in.quantity().multiply(in.unitPriceNet()));
            BigDecimal vat = Amounts.percentOf(net, rate);
            lines.add(new LineResult(in, net, vat, net.add(vat)));
            netByRate.merge(rate, net, BigDecimal::add);
        }
        List<RateTotal> byRate = new ArrayList<>();
        BigDecimal net = Amounts.ZERO;
        BigDecimal vat = Amounts.ZERO;
        for (Map.Entry<BigDecimal, BigDecimal> e : netByRate.entrySet()) {
            BigDecimal rNet = Amounts.scale(e.getValue());
            BigDecimal rVat = Amounts.percentOf(rNet, e.getKey());
            byRate.add(new RateTotal(e.getKey(), rNet, rVat, rNet.add(rVat)));
            net = net.add(rNet);
            vat = vat.add(rVat);
        }
        return new Totals(List.copyOf(lines), List.copyOf(byRate), net, vat, net.add(vat));
    }

    /** Net part of a gross amount at one rate: {@code gross / (1 + rate)}, rounded to grosze. */
    public static BigDecimal netOfGross(BigDecimal gross, BigDecimal rate) {
        BigDecimal divisor = BigDecimal.ONE.add(rate.divide(Amounts.HUNDRED, 6, RoundingMode.HALF_UP));
        return Amounts.scale(gross.divide(divisor, 6, RoundingMode.HALF_UP));
    }

    static BigDecimal normalizeRate(BigDecimal rate) {
        for (BigDecimal r : RATES) {
            if (r.compareTo(rate) == 0) {
                return r;
            }
        }
        throw new ValidationException(ErrorCodes.VALIDATION_FAILED, "Unsupported VAT rate " + rate.toPlainString()
                + " (allowed 0, 5, 8, 23)");
    }
}
