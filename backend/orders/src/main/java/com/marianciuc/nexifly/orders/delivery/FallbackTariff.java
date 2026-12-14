package com.marianciuc.nexifly.orders.delivery;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Orders-side delivery tariff used when logistic does not answer within the 2 s budget (note 08 §4 sequence:
 * "fallback-тариф (Haversine × 1,3 × ставка типа ТС), quoteSource=FALLBACK"). Vehicle rates and speeds are the
 * accepted design parameters of note 21 (§3.4 fallback speeds, vehicle table): {@code VAN_3_5T} 120 / 1,10 / 55 at
 * 60 km/h for ≤ 1 000 kg, {@code TRUCK_12T} 250 / 2,30 / 65 at 50 km/h (several trucks above 5 500 kg);
 * {@code P = C_solo × 0,9625} (ADR-025, note 35 §6).
 *
 * <p>Without a known pickup distance (inventory gave no sourcing data) the leg of the note 35 §5 worked example is
 * assumed (90 km / 2,5 h, TRUCK_12T rates → {@code C_solo = 619,50}, {@code P = 596,27}). Pure and deterministic.
 */
public final class FallbackTariff {

    public static final BigDecimal ROAD_FACTOR = new BigDecimal("1.3");
    public static final BigDecimal PRICE_FACTOR = new BigDecimal("0.9625");
    static final BigDecimal DEFAULT_KM = new BigDecimal("90");
    static final BigDecimal DEFAULT_HOURS = new BigDecimal("2.5");

    record Rate(String vehicle, BigDecimal fixed, BigDecimal perKm, BigDecimal perHour, BigDecimal speedKmh,
                double capacityKg) {
    }

    static final Rate VAN = new Rate("VAN_3_5T", new BigDecimal("120"), new BigDecimal("1.10"), new BigDecimal("55"),
            new BigDecimal("60"), 1000);
    static final Rate TRUCK = new Rate("TRUCK_12T", new BigDecimal("250"), new BigDecimal("2.30"), new BigDecimal("65"),
            new BigDecimal("50"), 5500);

    /**
     * @param vehicle      vehicle type code, or {@code null} when the distance is unknown (caller shows its own label)
     * @param roadKm       estimated road distance (straight line × 1,3), or the default 90 km
     * @param distanceKnown false = the default worked-example leg was used
     */
    public record Estimate(BigDecimal soloCostNet, BigDecimal priceNet, String vehicle, BigDecimal roadKm,
                           BigDecimal hours, boolean distanceKnown) {
    }

    /**
     * @param weightKg       total weight of the shipment
     * @param straightLineKm Haversine pickup → drop-off; {@code null} when unknown
     */
    public static Estimate estimate(double weightKg, Double straightLineKm) {
        if (straightLineKm == null || straightLineKm.isNaN() || straightLineKm < 0) {
            BigDecimal solo = TRUCK.fixed().add(DEFAULT_KM.multiply(TRUCK.perKm()))
                    .add(DEFAULT_HOURS.multiply(TRUCK.perHour())).setScale(2, RoundingMode.HALF_UP);
            return new Estimate(solo, price(solo), null, DEFAULT_KM, DEFAULT_HOURS, false);
        }
        Rate rate = weightKg <= VAN.capacityKg() ? VAN : TRUCK;
        int vehicles = rate == TRUCK ? Math.max(1, (int) Math.ceil(weightKg / TRUCK.capacityKg())) : 1;
        BigDecimal km = BigDecimal.valueOf(straightLineKm).multiply(ROAD_FACTOR).setScale(1, RoundingMode.HALF_UP);
        BigDecimal hours = km.divide(rate.speedKmh(), 4, RoundingMode.HALF_UP);
        BigDecimal one = rate.fixed().add(km.multiply(rate.perKm())).add(hours.multiply(rate.perHour()));
        BigDecimal solo = one.multiply(BigDecimal.valueOf(vehicles)).setScale(2, RoundingMode.HALF_UP);
        String vehicle = vehicles > 1 ? vehicles + " × " + rate.vehicle() : rate.vehicle();
        return new Estimate(solo, price(solo), vehicle, km, hours.setScale(2, RoundingMode.HALF_UP), true);
    }

    private static BigDecimal price(BigDecimal solo) {
        return solo.multiply(PRICE_FACTOR).setScale(2, RoundingMode.HALF_UP);
    }

    private FallbackTariff() {
    }
}
