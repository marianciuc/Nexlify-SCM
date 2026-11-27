package com.marianciuc.nexifly.rfq.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Delivery quote of a bid (note 23 §4.1). The price comes from logistic {@code POST /api/v1/logistics/quotes}
 * ({@link #fromLogistics}); this formula is the fallback when logistic is unavailable (and the draft preview):
 * pallets × (20 + 0,16 PLN/km), fuel surcharge 9 %, window fee for the morning window, flagged
 * {@code estimated = true}. Either way the total is split into a fixed part (60 %) and per-line parts (40 % by line
 * value) so the award can re-quote a subset of the lines.
 */
public final class DeliveryEstimator {
    private DeliveryEstimator() {
    }

    static final double FUEL_PCT = 9;
    static final long WINDOW_FEE = 4392;
    static final String WINDOW = "8:00–12:00";
    static final long PALLET_VALUE = 450_000;
    static final int DEFAULT_KM = 300;
    /** {@link Bid.Delivery#source()} of a quote priced by this formula. */
    public static final String SOURCE = "ESTIMATOR";

    private static final Map<String, double[]> CITIES = Map.ofEntries(
            Map.entry("szczecin", new double[]{53.4285, 14.5528}),
            Map.entry("warszawa", new double[]{52.2297, 21.0122}),
            Map.entry("gdansk", new double[]{54.3520, 18.6466}),
            Map.entry("gdynia", new double[]{54.5189, 18.5305}),
            Map.entry("poznan", new double[]{52.4064, 16.9252}),
            Map.entry("lodz", new double[]{51.7592, 19.4560}),
            Map.entry("krakow", new double[]{50.0647, 19.9450}),
            Map.entry("wroclaw", new double[]{51.1079, 17.0385}),
            Map.entry("katowice", new double[]{50.2649, 19.0238}),
            Map.entry("bydgoszcz", new double[]{53.1235, 18.0084}),
            Map.entry("lublin", new double[]{51.2465, 22.5684}));

    public record LineValue(String rfqLineId, long value) {
    }

    public static Bid.Delivery quote(String fromCity, String toCity, List<LineValue> lines) {
        int pallets = pallets(lines);
        int km = distanceKm(fromCity, toCity);
        long transport = Math.round(pallets * (2000 + 16.0 * km));
        long fuel = Math.round(transport * FUEL_PCT / 100);
        long total = transport + fuel + WINDOW_FEE;
        Split split = split(total, lines);
        return new Bid.Delivery(pallets, km, Cents.str(transport), FUEL_PCT, Cents.str(fuel), WINDOW,
                Cents.str(WINDOW_FEE), Cents.str(total), Cents.str(split.base()), split.perLine());
    }

    /**
     * Logistic quote → bid delivery: the whole price is the transport line (logistic's tariff already contains fuel
     * and the window, vault 21 §7), {@code estimated = false}.
     */
    public static Bid.Delivery fromLogistics(List<LineValue> lines, int km, long priceCents, String quoteId,
                                             String source) {
        Split split = split(priceCents, lines);
        return new Bid.Delivery(pallets(lines), Math.max(0, km), Cents.str(priceCents), 0, "0.00", WINDOW, "0.00",
                Cents.str(priceCents), Cents.str(split.base()), split.perLine(), false, quoteId, source);
    }

    /** Pallet estimate from the goods value (rfq has no weights): 1 pallet per 4 500 PLN, 1..33. */
    public static int pallets(List<LineValue> lines) {
        long goods = lines.stream().mapToLong(LineValue::value).sum();
        return (int) Math.max(1, Math.min(33, (goods + PALLET_VALUE - 1) / PALLET_VALUE));
    }

    record Split(long base, Map<String, String> perLine) {
    }

    static Split split(long total, List<LineValue> lines) {
        long goods = lines.stream().mapToLong(LineValue::value).sum();
        long base = Math.round(total * 0.6);
        Map<String, String> perLine = new LinkedHashMap<>();
        long rest = total - base;
        long assigned = 0;
        for (int i = 0; i < lines.size(); i++) {
            LineValue l = lines.get(i);
            long part = i == lines.size() - 1 ? rest - assigned
                    : goods == 0 ? rest / lines.size() : Math.round((double) rest * l.value() / goods);
            assigned += part;
            perLine.put(l.rfqLineId(), Cents.str(part));
        }
        return new Split(base, perLine);
    }

    public static int distanceKm(String fromCity, String toCity) {
        double[] a = coords(fromCity);
        double[] b = coords(toCity);
        if (a == null || b == null) {
            return DEFAULT_KM;
        }
        double dLat = Math.toRadians(b[0] - a[0]);
        double dLon = Math.toRadians(b[1] - a[1]);
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(a[0]))
                * Math.cos(Math.toRadians(b[0])) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        double km = 6371 * 2 * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h));
        // road distance ≈ 1,25 × great circle; same city → 12 km of urban driving
        return (int) Math.max(12, Math.round(km * 1.25));
    }

    private static double[] coords(String city) {
        if (city == null) {
            return null;
        }
        String key = java.text.Normalizer.normalize(city.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replace("ł", "l");
        for (var e : CITIES.entrySet()) {
            if (key.contains(e.getKey())) {
                return e.getValue();
            }
        }
        return null;
    }

}
