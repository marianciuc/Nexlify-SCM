package com.marianciuc.nexifly.logistic.costing;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;

/**
 * Trip cost formula shared by the tariff (quotes, solo estimates) and the planning run (trip cost, solo-trip
 * baseline): {@code C = fixed + km · rate_km + h · rate_h} (vault 21 §7), PLN net with 2 decimals. Kept in a package
 * of its own (depends on the domain only) so that both sides price trips with one formula.
 */
public final class TripCost {

    private static final int SCALE = 2;

    private TripCost() {
    }

    public static BigDecimal cost(VehicleTypeEn type, double km, double minutes) {
        BigDecimal value = type.getFixedCost()
                .add(type.getRatePerKm().multiply(BigDecimal.valueOf(km)))
                .add(type.getRatePerHour().multiply(BigDecimal.valueOf(minutes / 60.0)));
        return value.setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** Overtime premium: cost_h × premium minutes (vault 38 §3); 0 when there is none. */
    public static BigDecimal overtimePremium(VehicleTypeEn type, double premiumMinutes) {
        if (premiumMinutes <= 0) {
            return BigDecimal.ZERO.setScale(SCALE);
        }
        return type.getRatePerHour().multiply(BigDecimal.valueOf(premiumMinutes / 60.0))
                .setScale(SCALE, RoundingMode.HALF_UP);
    }
}
