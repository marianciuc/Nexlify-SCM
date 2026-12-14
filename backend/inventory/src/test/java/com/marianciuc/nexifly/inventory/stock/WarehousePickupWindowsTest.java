package com.marianciuc.nexifly.inventory.stock;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** WarehouseUpserted.pickupWindows must carry {from, to}: logistic reads them into the pickup point window. */
class WarehousePickupWindowsTest {

    @Test
    void parsesOpeningHoursIntoFromTo() {
        List<Map<String, Object>> windows = WarehouseService.pickupWindows("pn–pt 6:00–22:00");

        assertThat(windows).singleElement().satisfies(w -> {
            assertThat(w).containsEntry("from", "06:00").containsEntry("to", "22:00");
            assertThat(w).containsEntry("label", "pn–pt 6:00–22:00");
        });
    }

    @Test
    void keepsLabelOnlyWhenNoTimesArePresent() {
        assertThat(WarehouseService.pickupWindows("całodobowo")).singleElement()
                .satisfies(w -> assertThat(w).doesNotContainKeys("from", "to").containsEntry("label", "całodobowo"));
        assertThat(WarehouseService.pickupWindows(null)).hasSize(1);
    }
}
