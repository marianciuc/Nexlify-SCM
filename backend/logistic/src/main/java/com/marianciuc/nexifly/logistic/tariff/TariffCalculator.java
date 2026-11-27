package com.marianciuc.nexifly.logistic.tariff;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;

/**
 * Delivery economics (vault 21 §7–8, ADR-025, note 35 §6). Pure functions, money in PLN net with 2 decimals.
 * <ul>
 *   <li>{@code C = fixed + km · rate_km + h · rate_h} — trip cost / solo cost</li>
 *   <li>{@code P = C_solo · (1 + m) · (1 − d_share · ŝ)} — consolidation tariff</li>
 *   <li>{@code C_alloc,i = C_trip · C_solo,i / Σ C_solo} — allocation, Σ C_alloc = C_trip exactly</li>
 * </ul>
 */
public final class TariffCalculator {

    private static final int SCALE = 2;

    private TariffCalculator() {
    }

    public static BigDecimal cost(VehicleTypeEn type, double km, double minutes) {
        BigDecimal value = type.getFixedCost()
                .add(type.getRatePerKm().multiply(BigDecimal.valueOf(km)))
                .add(type.getRatePerHour().multiply(BigDecimal.valueOf(minutes / 60.0)));
        return value.setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** Overtime factor above the 10 h target shift (vault 38 §3, design parameter). */
    public static final BigDecimal OVERTIME_FACTOR = new BigDecimal("1.5");

    /** Extra cost of overtime: minutes above the target shift × cost_h × (1.5 − 1). */
    public static BigDecimal overtimePremium(VehicleTypeEn type, double overtimeMinutes) {
        if (overtimeMinutes <= 0) {
            return BigDecimal.ZERO.setScale(SCALE);
        }
        return type.getRatePerHour().multiply(OVERTIME_FACTOR.subtract(BigDecimal.ONE))
                .multiply(BigDecimal.valueOf(overtimeMinutes / 60.0)).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** P = C_solo · (1 + m) · (1 − d_share · ŝ); ŝ is clamped to [0; 0.5] (ADR-025). */
    public static BigDecimal price(BigDecimal soloCost, BigDecimal margin, BigDecimal dShare, BigDecimal forecastFill) {
        BigDecimal s = clamp(forecastFill);
        BigDecimal factor = BigDecimal.ONE.add(margin).multiply(BigDecimal.ONE.subtract(dShare.multiply(s)));
        return soloCost.multiply(factor).setScale(SCALE, RoundingMode.HALF_UP);
    }

    public static BigDecimal clamp(BigDecimal forecastFill) {
        if (forecastFill == null || forecastFill.signum() < 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal max = new BigDecimal("0.5");
        return forecastFill.compareTo(max) > 0 ? max : forecastFill;
    }

    /**
     * Allocates {@code tripCost} proportionally to the solo costs; the rounding remainder goes to the largest share
     * so that the parts sum to the trip cost exactly (T-OPT-07).
     */
    public static List<BigDecimal> allocate(BigDecimal tripCost, List<BigDecimal> soloCosts) {
        List<BigDecimal> result = new ArrayList<>();
        if (soloCosts.isEmpty()) {
            return result;
        }
        BigDecimal total = soloCosts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal trip = tripCost.setScale(SCALE, RoundingMode.HALF_UP);
        int largest = 0;
        for (int i = 0; i < soloCosts.size(); i++) {
            BigDecimal share = total.signum() == 0
                    ? trip.divide(BigDecimal.valueOf(soloCosts.size()), SCALE, RoundingMode.DOWN)
                    : trip.multiply(soloCosts.get(i)).divide(total, SCALE, RoundingMode.DOWN);
            result.add(share);
            if (soloCosts.get(i).compareTo(soloCosts.get(largest)) > 0) {
                largest = i;
            }
        }
        BigDecimal remainder = trip.subtract(result.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        result.set(largest, result.get(largest).add(remainder));
        return result;
    }

    /** S = Σ C_solo − Σ C_trip. */
    public static BigDecimal savings(BigDecimal soloTotal, BigDecimal planTotal) {
        return soloTotal.subtract(planTotal).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** S% = S / Σ C_solo (fraction, 4 decimals); 0 when there is no solo cost. */
    public static double savingsShare(BigDecimal soloTotal, BigDecimal planTotal) {
        if (soloTotal.signum() == 0) {
            return 0;
        }
        return savings(soloTotal, planTotal).divide(soloTotal, 4, RoundingMode.HALF_UP).doubleValue();
    }

    /** Platform margin on a shipment M = P − C_alloc. */
    public static BigDecimal margin(BigDecimal price, BigDecimal allocated) {
        return price.subtract(allocated).setScale(SCALE, RoundingMode.HALF_UP);
    }
}
