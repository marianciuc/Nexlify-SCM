package com.marianciuc.nexifly.analytics.profit;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** Splits a money total over weights to the grosz: largest remainder, so the parts always add up to the total. */
final class Allocation {

    private Allocation() {
    }

    static BigDecimal[] split(BigDecimal total, List<BigDecimal> weights) {
        int n = weights.size();
        BigDecimal[] parts = new BigDecimal[n];
        if (n == 0) {
            return parts;
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal w : weights) {
            sum = sum.add(w == null || w.signum() < 0 ? BigDecimal.ZERO : w);
        }
        long totalGr = total.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
        long[] gr = new long[n];
        BigDecimal[] remainder = new BigDecimal[n];
        long assigned = 0;
        for (int i = 0; i < n; i++) {
            BigDecimal w = weights.get(i) == null || weights.get(i).signum() < 0 ? BigDecimal.ZERO : weights.get(i);
            BigDecimal exact = sum.signum() == 0
                    ? BigDecimal.valueOf(totalGr).divide(BigDecimal.valueOf(n), 10, RoundingMode.HALF_UP)
                    : BigDecimal.valueOf(totalGr).multiply(w).divide(sum, 10, RoundingMode.HALF_UP);
            BigDecimal floor = exact.setScale(0, RoundingMode.FLOOR);
            gr[i] = floor.longValueExact();
            remainder[i] = exact.subtract(floor);
            assigned += gr[i];
        }
        long left = totalGr - assigned; // may be negative for a negative total
        while (left != 0) {
            int best = 0;
            for (int i = 1; i < n; i++) {
                if (left > 0 ? remainder[i].compareTo(remainder[best]) > 0 : remainder[i].compareTo(remainder[best]) < 0) {
                    best = i;
                }
            }
            gr[best] += Long.signum(left);
            remainder[best] = left > 0 ? BigDecimal.valueOf(-1) : BigDecimal.valueOf(2);
            left -= Long.signum(left);
        }
        for (int i = 0; i < n; i++) {
            parts[i] = BigDecimal.valueOf(gr[i], 2);
        }
        return parts;
    }
}
