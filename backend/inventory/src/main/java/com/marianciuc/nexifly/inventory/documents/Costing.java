package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Landed-cost maths in integer grosze, identical to the frontend ({@code warehouse/documents.ts}: {@code allocateGrosze},
 * {@code priceLines}, {@code documentTotals}) so the SCR-307 preview and the posted document agree to the grosz.
 */
public final class Costing {

    public static final String KEY_WEIGHT = "weight";
    public static final String KEY_VALUE = "value";

    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal HALF = new BigDecimal("0.5");

    private Costing() {
    }

    /** Input of one priced line. */
    public record LineIn(int quantity, BigDecimal price, BigDecimal weightKgPerUnit, Long goodsOverrideGr) {

        public LineIn(int quantity, BigDecimal price, BigDecimal weightKgPerUnit) {
            this(quantity, price, weightKgPerUnit, null);
        }
    }

    /** Additional cost: signed amount in grosze and its allocation key ({@code weight | value}). */
    public record CostIn(long amountGr, String key) {
    }

    /** Priced line in grosze; {@code unitCostGr} is rounded to the grosz, {@code exactUnitCost} keeps 4 dp. */
    public record LineOut(long goodsGr, long allocatedGr, long valueGr, long unitCostGr, BigDecimal exactUnitCost) {
    }

    /** JS {@code Math.round}: floor(x + 0.5). */
    public static long round(BigDecimal value) {
        return value.add(HALF).setScale(0, RoundingMode.FLOOR).longValueExact();
    }

    /** Decimal PLN → grosze ({@code Math.round(Number(d) * 100)}). */
    public static long toGr(BigDecimal decimal) {
        return decimal == null ? 0 : round(decimal.movePointRight(2));
    }

    public static BigDecimal fromGr(long grosze) {
        return BigDecimal.valueOf(grosze, 2);
    }

    /**
     * Splits {@code total} grosze by {@code weights} with the largest-remainder method so that the parts add up to the
     * total exactly (ties → lower index first). Zero/negative weight sum or zero total → all zeros.
     */
    public static long[] allocate(long total, List<BigDecimal> weights) {
        long[] parts = new long[weights.size()];
        BigDecimal sum = weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (sum.signum() <= 0 || total == 0 || weights.isEmpty()) {
            return parts;
        }
        long sign = total < 0 ? -1 : 1;
        BigDecimal abs = BigDecimal.valueOf(Math.abs(total));
        BigDecimal[] exact = new BigDecimal[weights.size()];
        BigDecimal[] frac = new BigDecimal[weights.size()];
        long allocated = 0;
        for (int i = 0; i < weights.size(); i++) {
            exact[i] = abs.multiply(weights.get(i)).divide(sum, MC);
            BigDecimal floor = exact[i].setScale(0, RoundingMode.FLOOR);
            parts[i] = floor.longValueExact();
            frac[i] = exact[i].subtract(floor);
            allocated += parts[i];
        }
        long left = abs.longValueExact() - allocated;
        List<Integer> order = IntStream.range(0, weights.size()).boxed()
                .sorted(Comparator.<Integer, BigDecimal>comparing(i -> frac[i]).reversed().thenComparing(i -> i))
                .toList();
        for (int k = 0; left > 0; k = (k + 1) % order.size(), left--) {
            parts[order.get(k)] += 1;
        }
        for (int i = 0; i < parts.length; i++) {
            parts[i] *= sign;
        }
        return parts;
    }

    /** Allocation base of a line: kg ({@code quantity × weightKgPerUnit}) or value ({@code quantity × price}). */
    public static BigDecimal keyWeight(LineIn line, String key) {
        if (!KEY_WEIGHT.equals(key) && line.goodsOverrideGr() != null) {
            return fromGoods(line.goodsOverrideGr());
        }
        BigDecimal perUnit = KEY_WEIGHT.equals(key) ? nz(line.weightKgPerUnit()) : nz(line.price());
        return perUnit.multiply(BigDecimal.valueOf(line.quantity()));
    }

    public static List<BigDecimal> keyWeights(List<LineIn> lines, String key) {
        return lines.stream().map(l -> keyWeight(l, key)).toList();
    }

    /** Lines with allocated additional costs, cost-inclusive unit cost and value ({@code priceLines}). */
    public static List<LineOut> priceLines(List<LineIn> lines, List<CostIn> costs) {
        long[] allocated = new long[lines.size()];
        for (CostIn cost : costs) {
            long[] parts = allocate(cost.amountGr(), keyWeights(lines, cost.key()));
            for (int i = 0; i < parts.length; i++) {
                allocated[i] += parts[i];
            }
        }
        List<LineOut> out = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            LineIn line = lines.get(i);
            long goods = goodsGr(line);
            long value = goods + allocated[i];
            long unitCostGr;
            BigDecimal exact;
            if (line.quantity() > 0) {
                BigDecimal perUnitGr = BigDecimal.valueOf(value).divide(BigDecimal.valueOf(line.quantity()), MC);
                unitCostGr = round(perUnitGr);
                exact = perUnitGr.movePointLeft(2).setScale(4, RoundingMode.HALF_UP);
            } else {
                unitCostGr = toGr(line.price());
                exact = nz(line.price()).setScale(4, RoundingMode.HALF_UP);
            }
            out.add(new LineOut(goods, allocated[i], value, unitCostGr, exact));
        }
        return out;
    }

    /**
     * {@code Math.round(quantity × toGr(price))}; a line entered in an additional unit carries its exact goods value
     * ({@code enteredQuantity × toGr(enteredPrice)}), because its base unit price is not a whole number of grosze.
     */
    public static long goodsGr(LineIn line) {
        return line.goodsOverrideGr() != null ? line.goodsOverrideGr() : line.quantity() * toGr(line.price());
    }

    private static BigDecimal fromGoods(long grosze) {
        return BigDecimal.valueOf(grosze, 2);
    }

    /** Document total = goods + entered costs ({@code documentTotals().total}). */
    public static long totalGr(List<LineIn> lines, List<CostIn> costs) {
        long goods = lines.stream().mapToLong(Costing::goodsGr).sum();
        long costSum = costs.stream().mapToLong(CostIn::amountGr).sum();
        return goods + costSum;
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
