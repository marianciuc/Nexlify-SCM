package com.marianciuc.nexifly.logistic.selfdelivery;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Wire types of {@code /api/v1/logistics/self-delivery} (WS-6 §5.12). Prices are decimal strings. */
public final class SelfDeliveryDtos {

    private SelfDeliveryDtos() {
    }

    public record SelfDeliveryView(boolean enabled, String depotCode, int radiusKm, String basePriceNet,
                                   String pricePerKmNet, int leadDays, long version, String updatedAt,
                                   String updatedBy) {
    }

    /** {@code null} fields keep the stored value; {@code version} (when sent) must be the current one. */
    public record SelfDeliveryInput(
            Boolean enabled,
            @Size(max = 16) String depotCode,
            @Min(5) @Max(300) Integer radiusKm,
            @Pattern(regexp = "\\d{1,10}(\\.\\d{1,2})?") String basePriceNet,
            @Pattern(regexp = "\\d{1,6}(\\.\\d{1,2})?") String pricePerKmNet,
            @Min(0) @Max(14) Integer leadDays,
            Long version) {
    }
}
