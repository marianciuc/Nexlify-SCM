package com.marianciuc.nexifly.analytics.forecast.seed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.ProductStock;
import com.marianciuc.nexifly.analytics.forecast.service.ForecastRunService;
import com.marianciuc.nexifly.analytics.forecast.service.ReplenishmentViews;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentItem;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentList;

/**
 * The seed against the stock the Agro-Pol stand held when it was calibrated (header of the seed): after one run every
 * required status appears. Date pinned to 2026-12-07 (a Monday), clock 10:00 Warsaw.
 */
class ForecastSeedCalibrationIT extends SeedItBase {

    @Autowired
    ForecastRunService runs;
    @Autowired
    ReplenishmentViews views;

    ReplenishmentList list;
    Map<String, ReplenishmentItem> bySku;

    @BeforeEach
    void seedAndRun() {
        CLOCK.set(Instant.parse("2026-12-07T09:00:00Z"));
        applySeed("2026-12-07");
        // available per product on the stand; RN-M-100 also has 100 on a sent purchase order
        when(snapshots.snapshot(any())).thenReturn(snap(
                stock(product(10), "CP-FL-5", 60),
                stock(product(9), "CP-ODT-10", 150),
                stock(product(8), "CP-PRO-5", 480),
                stock(product(12), "FS-20-500", 0),
                stock(product(1), "FS-23-500", 1727),
                stock(product(11), "NO-50-1000", 12000),
                stock(product(7), "RN-M-100", "RN-M-100", "Group", "ACTIVE", 480, 470, 100, "0.00"),
                stock(product(4), "TP-48-66", 4500)));
        runs.runManual(AGRO, ANNA);
        list = views.list(AGRO, null, null, null, null);
        bySku = list.items().stream().collect(Collectors.toMap(ReplenishmentItem::sku, i -> i));
    }

    String table() {
        return list.items().stream().map(i -> "%s %s class=%s method=%s d=%s L=%s ss=%s rop=%s avail=%s onOrder=%s wape=%s/%s supplier=%s"
                .formatted(i.sku(), i.status(), i.demandClass(), i.method(), i.forecastWeekly(), i.leadTimeDays(),
                        i.safetyStock(), i.reorderPoint(), i.available(), i.onOrder(), i.wape(), i.wapeQuality(),
                        i.supplier())).collect(Collectors.joining("\n", "\n", "\n"));
    }

    @Test
    void everyRequiredStatusAppears() {
        assertThat(bySku.get("FS-20-500").status()).as(table()).isEqualTo("ORDER_NOW");
        assertThat(bySku.get("TP-48-66").status()).as(table()).isEqualTo("ORDER_SOON");
        assertThat(bySku.get("RN-M-100").status()).as(table()).isEqualTo("OK");
        assertThat(bySku.get("CP-PRO-5").status()).as(table()).isEqualTo("OVERSTOCK");
        assertThat(bySku.get("CP-FL-5").status()).as(table()).isEqualTo("DEAD");
        assertThat(bySku.get("NO-50-1000").status()).as(table()).isEqualTo("NO_HISTORY");
        assertThat(list.counts().entrySet().stream().filter(e -> List.of("ORDER_NOW", "ORDER_SOON", "OK", "OVERSTOCK",
                "DEAD", "NO_HISTORY").contains(e.getKey())).allMatch(e -> e.getValue() >= 1)).as(table()).isTrue();
        assertThat(bySku).containsKeys("FS-23-500", "CP-ODT-10");
    }

    @Test
    void methodsMatchProfiles() {
        assertThat(bySku.get("RN-M-100").method()).as(table()).isEqualTo("SBA");
        assertThat(bySku.get("CP-PRO-5").method()).as(table()).isEqualTo("SBA");
        assertThat(bySku.get("FS-23-500").method()).as(table()).isEqualTo("SES_SEASONAL");
    }

    @Test
    void lumpyHasLowQuality() {
        assertThat(bySku.get("CP-PRO-5").wapeQuality()).as(table()).isEqualTo("LOW");
    }

    @Test
    void lastSupplierOfTheOrderNowProductIsPakSerwis() {
        assertThat(bySku.get("FS-20-500").supplier().name()).as(table()).isEqualTo("Pak-Serwis sp. z o.o.");
    }
}
