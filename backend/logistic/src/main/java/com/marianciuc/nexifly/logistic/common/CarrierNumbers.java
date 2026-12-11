package com.marianciuc.nexifly.logistic.common;

import java.time.LocalDate;

import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import org.springframework.stereotype.Component;

/**
 * Human numbers per carrier. A partner's prefixes differ from the platform's so that two carriers' documents in one
 * order cannot be confused: shipments {@code DW/2026/12/0001} ("dostawa własna"), trips {@code TW-0001}.
 */
@Component
public class CarrierNumbers {

    private static final long PLATFORM_SHIPMENT_FLOOR = 100;
    private static final long PLATFORM_TRIP_FLOOR = 420;

    private final NumberSequences sequences;

    public CarrierNumbers(NumberSequences sequences) {
        this.sequences = sequences;
    }

    public static String shipmentPrefix(CarrierScope scope) {
        return scope.isPlatform() ? "DST" : "DW";
    }

    public static String tripPrefix(CarrierScope scope) {
        return scope.isPlatform() ? "TR" : "TW";
    }

    /** {@code DST/2026/12/0087} for the platform, {@code DW/2026/12/0001} for a partner. */
    public String shipmentNumber(CarrierScope scope, LocalDate date) {
        String key = String.format("%s/%d/%02d", shipmentPrefix(scope), date.getYear(), date.getMonthValue());
        return key + "/" + String.format("%04d", sequences.next(scope, key, scope.isPlatform() ? PLATFORM_SHIPMENT_FLOOR : 0));
    }

    /** {@code TR-0413} for the platform, {@code TW-0001} for a partner. */
    public String tripNumber(CarrierScope scope) {
        String prefix = tripPrefix(scope);
        return prefix + "-" + String.format("%04d", sequences.next(scope, prefix, scope.isPlatform() ? PLATFORM_TRIP_FLOOR : 0));
    }
}
