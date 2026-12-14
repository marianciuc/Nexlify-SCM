package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.AgeBucket;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.ProductStock;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.StockHealthItem;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.StockHealthView;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;

/** Dead stock and ageing (spec §5.14): live snapshot plus the demand series, on every plan. */
class StockHealthIT extends ForecastServiceItBase {

    static final UUID PA = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    static final UUID PD = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    static final UUID PS = UUID.fromString("00000000-0000-0000-0000-0000000000b3");
    static final UUID PN = UUID.fromString("00000000-0000-0000-0000-0000000000b4");
    static final UUID PX = UUID.fromString("00000000-0000-0000-0000-0000000000b5");

    @Autowired
    StockHealthService service;

    static AgeBucket bucket(String name, int qty, String value) {
        return new AgeBucket(name, qty, new BigDecimal(value));
    }

    static ProductStock stockOf(UUID id, String sku, int available, String value, AgeBucket... ageing) {
        return new ProductStock(id, sku, "Name " + sku, "szt.", "G", "ACTIVE", available, 0, 0, available, 0,
                new BigDecimal(value), null, List.of(ageing), null, null, List.of(), null);
    }

    StockHealthItem item(StockHealthView v, UUID id) {
        return v.items().stream().filter(i -> i.productId().equals(id.toString())).findFirst().orElseThrow();
    }

    @Autowired
    org.springframework.jdbc.core.JdbcTemplate identityJdbc;

    @Test
    void viewStoresProductIdentityForTheNameLessScreens() {
        when(snapshots.snapshot(A)).thenReturn(snap(stockOf(P1, "P-1", 8, "80.50", bucket("D0_30", 8, "80.50"))));

        service.view(A, null);

        assertThat(identityJdbc.queryForList("SELECT sku || '|' || name FROM product_dim WHERE company_id = ? AND product_id = ?",
                String.class, A, P1)).containsExactly("P-1|Name P-1");
    }

    @Test
    void bucketsAndTotalsFromSnapshot() {
        weeklySales(A, P2, 4, 2);
        when(snapshots.snapshot(A)).thenReturn(snap(
                stockOf(P1, "P-1", 8, "80.50", bucket("D0_30", 5, "50.00"), bucket("D91_180", 3, "30.50")),
                stockOf(P2, "P-2", 6, "28.00", bucket("D0_30", 2, "20.00"), bucket("D365_PLUS", 4, "8.00"))));

        StockHealthView v = service.view(A, null);

        assertThat(v.asOf()).isEqualTo("2026-12-08T10:00:00Z");
        assertThat(v.deadStockDays()).isEqualTo(90);
        assertThat(v.ageing()).extracting("bucket").containsExactly("D0_30", "D31_90", "D91_180", "D181_365",
                "D365_PLUS");
        assertThat(v.ageing()).extracting("qty").containsExactly(7, 0, 3, 0, 4);
        assertThat(v.ageing()).extracting("valueNet").containsExactly("70.00", "0.00", "30.50", "0.00", "8.00");
        assertThat(v.totals().available()).isEqualTo(14);
        assertThat(v.totals().valueNet()).isEqualTo("108.50");
        assertThat(v.totals().deadCount()).isEqualTo(1);
        assertThat(v.totals().deadValueNet()).isEqualTo("80.50");
        // every item carries all five buckets, the missing ones as zero
        assertThat(item(v, P1).ageing()).hasSize(5);
        assertThat(item(v, P1).ageing().get(1).qty()).isZero();
        assertThat(item(v, P1).valueNet()).isEqualTo("80.50");
        // dead first
        assertThat(v.items()).extracting("productId").containsExactly(P1.toString(), P2.toString());
    }

    @Test
    void statusesDeadSlowNewActive() {
        weeklySales(A, PA, 20, 10);
        sale(A, PD, CLOCK.instant().minus(Duration.ofDays(200)), 3);
        weeklySales(A, PS, 13, 1);
        when(snapshots.snapshot(A)).thenReturn(snap(
                stockOf(PA, "PA", 40, "400.00", bucket("D31_90", 40, "400.00")),
                stockOf(PD, "PD", 5, "50.00", bucket("D181_365", 5, "50.00")),
                stockOf(PS, "PS", 100, "100.00", bucket("D31_90", 100, "100.00")),
                stockOf(PN, "PN", 3, "30.00", bucket("D0_30", 3, "30.00")),
                stockOf(PX, "PX", 7, "70.00", bucket("D181_365", 7, "70.00"))));

        StockHealthView v = service.view(A, null);

        StockHealthItem active = item(v, PA);
        assertThat(active.status()).isEqualTo("ACTIVE");
        assertThat(active.velocity13w()).isEqualTo(10.0);
        assertThat(active.velocity4w()).isEqualTo(10.0);
        assertThat(active.velocity52w()).isEqualTo(3.85);
        assertThat(active.trend()).isEqualTo(0.0);
        assertThat(active.coverWeeks()).isEqualTo(4.0);
        assertThat(active.daysWithoutSale()).isEqualTo(6);
        assertThat(active.lastSaleAt()).isNotNull();

        StockHealthItem dead = item(v, PD);
        assertThat(dead.status()).isEqualTo("DEAD");
        assertThat(dead.daysWithoutSale()).isEqualTo(200);
        assertThat(dead.coverWeeks()).isNull();
        assertThat(dead.trend()).isNull();

        StockHealthItem slow = item(v, PS);
        assertThat(slow.status()).isEqualTo("SLOW");
        assertThat(slow.coverWeeks()).isEqualTo(100.0);

        StockHealthItem fresh = item(v, PN);
        assertThat(fresh.status()).isEqualTo("NEW");
        assertThat(fresh.daysWithoutSale()).isNull();
        assertThat(fresh.lastSaleAt()).isNull();

        // never sold, oldest stock 181+ days: the age of the stock stands in for the last sale
        assertThat(item(v, PX).status()).isEqualTo("DEAD");
        assertThat(item(v, PX).daysWithoutSale()).isNull();
        assertThat(v.items()).extracting("status").containsExactly("DEAD", "DEAD", "SLOW", "NEW", "ACTIVE");
    }

    @Test
    void thresholdFromParamOrSettingOrNinety() {
        // idle 60 days: dead only under a threshold of 60 or less
        sale(A, P1, CLOCK.instant().minus(Duration.ofDays(60)), 1);
        sale(B, P1, CLOCK.instant().minus(Duration.ofDays(60)), 1);
        when(snapshots.snapshot(any())).thenReturn(snap(
                stockOf(P1, "P-1", 5, "50.00", bucket("D31_90", 5, "50.00"))));
        for (UUID company : List.of(A, B)) {
            jdbc.update("INSERT INTO forecast_settings (company_id, dead_stock_days, updated_at) VALUES (?, 30, now())",
                    company);
        }
        startPlan(A);
        forecastPlan(B);

        // START: the company setting is a Pro value, 90 applies; the parameter wins
        StockHealthView start = service.view(A, null);
        assertThat(start.deadStockDays()).isEqualTo(90);
        assertThat(item(start, P1).status()).isNotEqualTo("DEAD");
        assertThat(service.view(A, 30).deadStockDays()).isEqualTo(30);
        assertThat(item(service.view(A, 30), P1).status()).isEqualTo("DEAD");

        // FORECAST: the setting (30) applies without a parameter, a parameter overrides it
        StockHealthView pro = service.view(B, null);
        assertThat(pro.deadStockDays()).isEqualTo(30);
        assertThat(item(pro, P1).status()).isEqualTo("DEAD");
        assertThat(service.view(B, 120).deadStockDays()).isEqualTo(120);
        assertThat(item(service.view(B, 120), P1).status()).isNotEqualTo("DEAD");
    }

    @Test
    void deadDaysOutOfRangeIs400() {
        when(snapshots.snapshot(A)).thenReturn(snap());
        for (int bad : new int[] {29, 366, 0, -5}) {
            assertThatThrownBy(() -> service.view(A, bad)).isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getCode()).isEqualTo(ErrorCodes.VALIDATION_FAILED);
        }
        assertThat(service.view(A, 30).deadStockDays()).isEqualTo(30);
        assertThat(service.view(A, 365).deadStockDays()).isEqualTo(365);
    }

    @Test
    void inventoryDownIs503() {
        when(snapshots.snapshot(A)).thenThrow(new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE,
                HttpStatus.SERVICE_UNAVAILABLE, "inventory is unavailable"));
        assertThatThrownBy(() -> service.view(A, null)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo(ErrorCodes.DEPENDENCY_UNAVAILABLE);
    }

    @Test
    void firstReceiptOfThePzDecidesNewAndDeadForNeverSold() {
        // never sold; the first PZ is 10 days old, so NEW; another product's first PZ is 120 days old, so DEAD
        UUID po = UUID.randomUUID();
        receipt(A, P1, SUPPLIER, "S", po, CLOCK.instant().minus(Duration.ofDays(12)),
                CLOCK.instant().minus(Duration.ofDays(10)), 5);
        receipt(A, P2, SUPPLIER, "S", po, CLOCK.instant().minus(Duration.ofDays(122)),
                CLOCK.instant().minus(Duration.ofDays(120)), 5);
        when(snapshots.snapshot(A)).thenReturn(snap(
                stockOf(P1, "P-1", 5, "25.00", bucket("D0_30", 5, "25.00")),
                stockOf(P2, "P-2", 5, "25.00", bucket("D0_30", 5, "25.00"))));

        StockHealthView v = service.view(A, null);

        assertThat(item(v, P1).status()).isEqualTo("NEW");
        assertThat(item(v, P2).status()).isEqualTo("DEAD");
    }

    @Test
    void productsWithoutStockAreLeftOut() {
        when(snapshots.snapshot(A)).thenReturn(snap(stockOf(P1, "P-1", 0, "0.00"),
                stockOf(P2, "P-2", 2, "4.00", bucket("D0_30", 2, "4.00"))));
        assertThat(service.view(A, null).items()).extracting("productId").containsExactly(P2.toString());
    }
}
