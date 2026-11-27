package com.marianciuc.nexifly.logistic.trip;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** {@code ShipmentDelivered.shortages[].offerId} (vault 06 §4): resolved from the shipment lines, not always null. */
class ShortageOfferTest {

    private static final Map<String, Object> GLOVES = Map.of("offerId", "o-1", "sku", "5901234000011",
            "name", "Rękawice nitrylowe M, 100 szt.", "qty", "10");
    private static final Map<String, Object> FOIL = Map.of("offerId", "o-2", "sku", "5901234000028",
            "name", "Folia stretch 23 µm", "qty", "4");

    @Test
    void singleLineShipmentGivesItsOffer() {
        assertThat(DriverService.offerOf(Map.of("sscc", "x", "label", "Paleta 1/1"), List.of(GLOVES))).isEqualTo("o-1");
    }

    @Test
    void damageLabelSelectsTheLine() {
        List<Map<String, Object>> lines = List.of(GLOVES, FOIL);
        assertThat(DriverService.offerOf(Map.of("label", "Folia stretch 23 µm"), lines)).isEqualTo("o-2");
        assertThat(DriverService.offerOf(Map.of("label", "SKU 5901234000011"), lines)).isEqualTo("o-1");
        assertThat(DriverService.offerOf(Map.of("label", "x", "offerId", "o-9"), lines)).isEqualTo("o-9");
        assertThat(DriverService.offerOf(Map.of("label", "Paleta 2/3"), lines)).isNull();
        assertThat(DriverService.offerOf(Map.of(), List.of())).isNull();
    }
}
