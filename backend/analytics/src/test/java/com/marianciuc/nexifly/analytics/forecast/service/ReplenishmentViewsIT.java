package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.Level;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.ProductStock;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.AuditView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsInput;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentDetail;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentItem;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentList;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsInput;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SupplierRef;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;

/** What the replenishment screens read: the latest results of a company as items, details, runs and audit. */
class ReplenishmentViewsIT extends ForecastServiceItBase {

    static final UUID P3 = UUID.fromString("00000000-0000-0000-0000-0000000000a3");
    static final UUID P4 = UUID.fromString("00000000-0000-0000-0000-0000000000a4");
    static final UUID P5 = UUID.fromString("00000000-0000-0000-0000-0000000000a5");
    static final UUID WAREHOUSE = UUID.nameUUIDFromBytes("wh".getBytes());

    @Autowired
    ReplenishmentViews views;
    @Autowired
    ForecastRunService runs;
    @Autowired
    ForecastSettingsService settings;

    /** P1 order now, P2 overstock, P3 no history, P4 11 weeks, P5 dead (sold long ago). */
    void fiveProducts() {
        weeklySales(A, P1, 30, 10);
        weeklySales(A, P2, 30, 5);
        weeklySales(A, P4, 11, 4);
        for (int i = 40; i < 60; i++) {
            sale(A, P5, midWeek(AS_OF_WEEK.minusWeeks(i)), 3);
        }
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 5), stock(P2, "P-2", 1000),
                stock(P3, "P-3", 3), stock(P4, "P-4", 50), stock(P5, "P-5", 5)));
    }

    ReplenishmentItem item(ReplenishmentList list, UUID product) {
        return list.items().stream().filter(i -> i.productId().equals(product.toString())).findFirst().orElseThrow();
    }

    @Test
    void listFiltersSortsAndCounts() {
        fiveProducts();
        Instant sent = NOW.minus(Duration.ofDays(30));
        receipt(A, P1, SUPPLIER, "Hurt-Pol", UUID.randomUUID(), sent, sent.plus(Duration.ofDays(10)), 100);
        runs.runNightly(A);

        ReplenishmentList all = views.list(A, null, null, null, null);
        assertThat(all.run()).isNotNull();
        assertThat(all.run().trigger()).isEqualTo("NIGHTLY");
        assertThat(all.settings().version()).isZero();
        assertThat(all.counts()).containsOnlyKeys("ORDER_NOW", "ORDER_SOON", "OVERSTOCK", "DEAD", "OK", "NO_HISTORY",
                "EXCLUDED");
        assertThat(all.counts().get("ORDER_NOW")).isEqualTo(1);
        assertThat(all.counts().get("OVERSTOCK")).isEqualTo(1);
        assertThat(all.counts().get("NO_HISTORY")).isEqualTo(1);
        assertThat(all.counts().values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(5);

        ReplenishmentItem p1 = item(all, P1);
        assertThat(p1.status()).isEqualTo("ORDER_NOW");
        assertThat(p1.sku()).isEqualTo("P-1");
        assertThat(p1.unit()).isEqualTo("szt.");
        assertThat(p1.available()).isEqualTo(5);
        assertThat(p1.suggestedQty()).isPositive();
        assertThat(p1.supplier()).isEqualTo(new SupplierRef(SUPPLIER.toString(), "Hurt-Pol"));
        assertThat(p1.warehouseId()).isEqualTo(WAREHOUSE.toString());
        assertThat(item(all, P2).status()).isEqualTo("OVERSTOCK");
        assertThat(item(all, P2).excessQty()).isPositive();
        assertThat(item(all, P2).excessValue()).isNull();
        assertThat(item(all, P2).supplier()).isNull();
        assertThat(item(all, P2).warehouseId()).isNull();

        // default order: status (declaration order), then name
        List<String> statuses = all.items().stream().map(ReplenishmentItem::status).toList();
        assertThat(all.items().get(0).productId()).isEqualTo(P1.toString());
        assertThat(statuses.indexOf("OVERSTOCK")).isLessThan(statuses.indexOf("DEAD"));
        assertThat(statuses.indexOf("DEAD")).isLessThan(statuses.indexOf("NO_HISTORY"));

        assertThat(views.list(A, "ORDER_NOW", null, null, null).items()).extracting(ReplenishmentItem::productId)
                .containsExactly(P1.toString());
        // counts always describe the whole run, not the filter
        assertThat(views.list(A, "ORDER_NOW", null, null, null).counts()).isEqualTo(all.counts());
        assertThat(views.list(A, null, "p-2", null, null).items()).extracting(ReplenishmentItem::productId)
                .containsExactly(P2.toString());
        assertThat(views.list(A, null, null, SUPPLIER, null).items()).extracting(ReplenishmentItem::productId)
                .containsExactly(P1.toString());
        assertThat(views.list(A, "OK", "zzz", null, null).items()).isEmpty();

        assertThat(views.list(A, null, null, null, "name").items()).extracting(ReplenishmentItem::name)
                .containsExactly("P-1", "P-2", "P-3", "P-4", "P-5");
        List<ReplenishmentItem> bySuggested = views.list(A, null, null, null, "suggestedQty").items();
        assertThat(bySuggested.get(0).productId()).isEqualTo(P1.toString());
        assertThat(bySuggested).extracting(i -> i.suggestedQty()).isSortedAccordingTo((a, b) -> Integer.compare(b, a));
        List<ReplenishmentItem> byCover = views.list(A, null, null, null, "coverWeeks").items();
        assertThat(byCover.get(0).productId()).isEqualTo(P1.toString());
        assertThat(byCover.get(byCover.size() - 1).coverWeeks()).isNull();
        List<Double> covers = byCover.stream().map(ReplenishmentItem::coverWeeks).filter(c -> c != null).toList();
        assertThat(covers).isSorted();
    }

    @Test
    void emptyBeforeFirstRun() {
        fiveProducts();
        ReplenishmentList list = views.list(A, null, null, null, null);
        assertThat(list.run()).isNull();
        assertThat(list.items()).isEmpty();
        assertThat(list.counts()).hasSize(7).containsValue(0);
        assertThat(list.counts().values()).containsOnly(0);
        assertThat(list.settings().version()).isZero();
        assertThat(views.runs(A, 20)).isEmpty();
        assertThat(views.audit(A, null, 50)).isEmpty();
    }

    @Test
    void invalidSortOrStatusIs400() {
        for (Runnable bad : List.<Runnable>of(() -> views.list(A, "NOPE", null, null, null),
                () -> views.list(A, null, null, null, "price"), () -> views.list(A, "ok", null, null, null))) {
            assertThatThrownBy(bad::run).isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getCode()).isEqualTo(ErrorCodes.VALIDATION_FAILED);
        }
        for (String status : new String[] {"", " "}) {
            assertThat(views.list(A, status, null, null, "").items()).isEmpty();
        }
    }

    @Test
    void detailCarriesCalculationLeadTimeAndRuns() {
        weeklySales(A, P1, 60, 10);
        for (int i = 0; i < 3; i++) {
            Instant sent = NOW.minus(Duration.ofDays(40 + i * 10L));
            receipt(A, P1, SUPPLIER, "Hurt-Pol", UUID.randomUUID(), sent, sent.plus(Duration.ofDays(10)), 100);
        }
        when(snapshots.snapshot(any())).thenReturn(snap(withLevels(stock(P1, "P-1", 5),
                new Level(WAREHOUSE, "WAW1", 20, 80, 40), new Level(UUID.randomUUID(), "WAW2", null, null, null))));
        for (int i = 0; i < 21; i++) {
            CLOCK.set(NOW.plusSeconds(60L * i));
            runs.runNightly(A);
        }
        CLOCK.set(NOW.plusSeconds(60L * 21));
        settings.updateProduct(A, P1, new ProductSettingsInput(null, false, "uwaga", 0L), ANNA);

        ReplenishmentDetail d = views.detail(A, P1);
        assertThat(d.item().productId()).isEqualTo(P1.toString());
        assertThat(d.item().status()).isEqualTo("ORDER_NOW");
        assertThat(d.item().warehouseId()).isEqualTo(WAREHOUSE.toString());
        assertThat(d.runId()).isEqualTo(text("SELECT id::text FROM forecast_runs ORDER BY started_at DESC LIMIT 1"));
        assertThat(d.history()).hasSize(156);
        assertThat(d.history().get(155).week()).isEqualTo(AS_OF_WEEK.toString());
        assertThat(d.history().get(155).direct()).isEqualTo(10.0);
        assertThat(d.history().get(155).market()).isZero();
        assertThat(d.history().get(0).direct()).isZero();
        assertThat(d.forecast()).hasSize(12);
        assertThat(d.forecast().get(0).week()).isEqualTo(AS_OF_WEEK.plusWeeks(1).toString());
        assertThat(d.backtest()).hasSize(13);
        assertThat(d.candidates()).extracting(c -> c.method()).contains("MA4", "SES");
        assertThat(d.baselineWape()).isNotNull();
        assertThat(d.seasonality().indices()).isEmpty();
        assertThat(d.seasonality().strength()).isEqualTo("NONE");
        assertThat(d.seasonality().reason()).isEqualTo("SHORT_HISTORY");
        assertThat(d.seasonality().years()).isEmpty();

        assertThat(d.leadTime().source()).isEqualTo("OBSERVED_PRODUCT");
        assertThat(d.leadTime().days()).isEqualTo(10.0);
        assertThat(d.leadTime().sdDays()).isZero();
        assertThat(d.leadTime().observations()).hasSize(3);
        assertThat(d.leadTime().observations()).allSatisfy(o -> {
            assertThat(o.days()).isEqualTo(10);
            assertThat(o.supplierName()).isEqualTo("Hurt-Pol");
            assertThat(o.purchaseOrderNumber()).isEqualTo("ZZ/1");
            assertThat(o.documentNumber()).isEqualTo("PZ/1");
        });
        assertThat(d.leadTime().observations().get(0).firstReceiptOn())
                .isLessThan(d.leadTime().observations().get(2).firstReceiptOn());

        var stored = jdbc.queryForMap("""
                SELECT dlt, safety_stock, reorder_point, order_up_to, forecast_weekly, sigma_e
                FROM forecast_results WHERE run_id = ?::uuid AND product_id = ?""", d.runId(), P1);
        var c = d.calculation();
        assertThat(c).isNotNull();
        assertThat(c.dlt()).isCloseTo(((BigDecimal) stored.get("dlt")).doubleValue(),
                org.assertj.core.data.Offset.offset(0.005));
        assertThat(c.safetyStock()).isCloseTo(((BigDecimal) stored.get("safety_stock")).doubleValue(),
                org.assertj.core.data.Offset.offset(0.005));
        assertThat(c.reorderPoint()).isEqualTo(stored.get("reorder_point"));
        assertThat(c.orderUpTo()).isEqualTo(stored.get("order_up_to"));
        assertThat(c.d()).isCloseTo(((BigDecimal) stored.get("forecast_weekly")).doubleValue(),
                org.assertj.core.data.Offset.offset(0.005));
        assertThat(c.sigmaE()).isEqualTo(((BigDecimal) stored.get("sigma_e")).doubleValue());
        assertThat(c.sigmaESource()).isEqualTo("BACKTEST");
        assertThat(c.z()).isEqualTo(1.6449);
        assertThat(c.serviceLevel()).isEqualTo("0.950");
        assertThat(c.reviewWeeks()).isEqualTo(2);
        assertThat(c.leadTimeWeeks()).isEqualTo(1.4286);
        assertThat(c.sigmaLWeeks()).isZero();
        assertThat(c.position()).isEqualTo(5);
        assertThat(d.item().reorderPoint()).isEqualTo(c.reorderPoint());
        assertThat(d.item().safetyStock()).isEqualTo(c.safetyStock());

        assertThat(d.levels()).hasSize(2);
        assertThat(d.levels().get(0).warehouseId()).isEqualTo(WAREHOUSE.toString());
        assertThat(d.levels().get(0).code()).isEqualTo("WAW1");
        assertThat(d.levels().get(0).reorderPoint()).isEqualTo(20);
        assertThat(d.levels().get(0).maxLevel()).isEqualTo(80);
        assertThat(d.levels().get(0).reorderQty()).isEqualTo(40);
        assertThat(d.levels().get(1).reorderPoint()).isNull();

        assertThat(d.runs()).hasSize(20);
        assertThat(d.runs().get(0).runId()).isEqualTo(d.runId());
        assertThat(d.runs().get(0).trigger()).isEqualTo("NIGHTLY");
        assertThat(d.runs().get(0).requestedByEmail()).isEqualTo("system");
        assertThat(d.runs().get(0).reorderPoint()).isEqualTo(c.reorderPoint());
        assertThat(d.runs().get(0).finishedAt()).isGreaterThan(d.runs().get(19).finishedAt());
        assertThat(d.productSettings().note()).isEqualTo("uwaga");
        assertThat(d.productSettings().version()).isEqualTo(1);
    }

    @Test
    void detailIsFrozenAtTheRun() {
        weeklySales(A, P1, 60, 10);
        for (int i = 0; i < 3; i++) {
            Instant sent = NOW.minus(Duration.ofDays(40 + i * 10L));
            receipt(A, P1, SUPPLIER, "Hurt-Pol", UUID.randomUUID(), sent, sent.plus(Duration.ofDays(10)), 100);
        }
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 5)));
        runs.runNightly(A);
        ReplenishmentDetail before = views.detail(A, P1);

        // a PZ posted after the run, an old one reversed, and a sale: nothing the detail explains may move
        Instant sent = NOW.minus(Duration.ofDays(3));
        receipt(A, P1, SUPPLIER, "Hurt-Pol", UUID.randomUUID(), sent, sent.plus(Duration.ofDays(30)), 100);
        jdbc.update("UPDATE direct_purchase_lines SET reversed_at = now() WHERE posted_at < ?",
                java.sql.Timestamp.from(NOW.minus(Duration.ofDays(35))));
        sale(A, P1, midWeek(AS_OF_WEEK), 500);
        CLOCK.set(NOW.plus(Duration.ofDays(400)));

        ReplenishmentDetail after = views.detail(A, P1);
        assertThat(after.leadTime()).isEqualTo(before.leadTime());
        assertThat(after.leadTime().observations()).hasSize(3);
        assertThat(after.calculation()).isEqualTo(before.calculation());
        assertThat(after.history().get(155).direct()).isEqualTo(510.0);   // history is live, numbers are not
    }

    @Test
    void shownCalculationReproducesTheStoredReorderPoint() {
        // lead times 10, 10, 11 days (mean 10.3333, sd 0.5774) and a large steady demand
        weeklySales(A, P1, 60, 1000);
        int[] days = {10, 10, 11};
        for (int i = 0; i < 3; i++) {
            Instant sent = NOW.minus(Duration.ofDays(40 + i * 10L));
            receipt(A, P1, SUPPLIER, "Hurt-Pol", UUID.randomUUID(), sent, sent.plus(Duration.ofDays(days[i])), 100);
        }
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 5)));
        runs.runNightly(A);

        var c = views.detail(A, P1).calculation();
        var stored = jdbc.queryForMap("SELECT reorder_point, order_up_to FROM forecast_results");
        assertThat(c.leadTimeWeeks()).isEqualTo(1.4762);
        assertThat(c.sigmaLWeeks()).isEqualTo(0.0825);
        assertThat(Math.ceil(c.dlt() + c.safetyStock())).isEqualTo(((Integer) stored.get("reorder_point")).doubleValue());
        assertThat(c.reorderPoint()).isEqualTo(stored.get("reorder_point"));
        assertThat(c.orderUpTo()).isEqualTo(stored.get("order_up_to"));
        assertThat(c.dlt()).isEqualTo(Math.round(c.d() * c.leadTimeWeeks() * 1e4) / 1e4, org.assertj.core.data.Offset.offset(0.2));
        double ss = c.z() * Math.sqrt(c.leadTimeWeeks() * c.sigmaE() * c.sigmaE()
                + c.d() * c.d() * c.sigmaLWeeks() * c.sigmaLWeeks());
        assertThat(c.safetyStock()).isCloseTo(ss, org.assertj.core.data.Offset.offset(0.5));
    }

    @Test
    void maseReasonIsExposed() {
        weeklySales(A, P1, 30, 10);
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 5)));
        runs.runNightly(A);
        var ma4 = views.detail(A, P1).candidates().stream().filter(x -> x.method().equals("MA4")).findFirst()
                .orElseThrow();
        assertThat(ma4.mase()).isNull();
        assertThat(ma4.maseReason()).isEqualTo("MASE_NO_BASELINE");
        assertThat(ma4.reason()).isNull();
    }

    @Test
    void detailOfASeasonalProductCarriesIndicesAndYears() {
        // three years of weekly demand with a summer peak → 104+ weeks → seasonal indices and per-year months
        for (int i = 0; i < 110; i++) {
            java.time.LocalDate week = AS_OF_WEEK.minusWeeks(i);
            int month = week.plusDays(3).getMonthValue();
            sale(A, P1, midWeek(week), month >= 6 && month <= 8 ? 30 : 5);
        }
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 5)));
        runs.runNightly(A);

        ReplenishmentDetail d = views.detail(A, P1);
        assertThat(d.seasonality().indices()).hasSize(12);
        assertThat(d.seasonality().reason()).isNull();
        assertThat(d.seasonality().years()).isNotEmpty();
        assertThat(d.seasonality().years()).allSatisfy(y -> assertThat(y.months()).hasSize(12));
        assertThat(d.seasonality().years()).extracting(y -> y.year()).isSorted();
        // a month absent from a year's weeks (before the history) is null, not 0
        assertThat(d.seasonality().years().get(0).months()).contains((Double) null);
        assertThat(d.seasonality().strength()).isIn("NONE", "WEAK", "STRONG");
    }

    @Test
    void detailOfUnknownProductIs404() {
        fiveProducts();
        runs.runNightly(A);
        assertThatThrownBy(() -> views.detail(A, UUID.randomUUID())).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo(ErrorCodes.NOT_FOUND);
        assertThatThrownBy(() -> views.detail(B, P1)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo(ErrorCodes.NOT_FOUND);
    }

    @Test
    void nullMetricsCarryAReason() {
        fiveProducts();
        runs.runNightly(A);
        ReplenishmentList list = views.list(A, null, null, null, null);

        ReplenishmentItem eleven = item(list, P4);
        assertThat(eleven.wape()).isNull();
        assertThat(eleven.wapeReason()).isEqualTo("TOO_FEW_WEEKS");
        assertThat(eleven.wapeQuality()).isNull();

        ReplenishmentItem never = item(list, P3);
        assertThat(never.status()).isEqualTo("NO_HISTORY");
        assertThat(never.wape()).isNull();
        assertThat(never.wapeReason()).isEqualTo("TOO_FEW_WEEKS");
        assertThat(never.coverWeeks()).isNull();
        assertThat(never.suggestedQty()).isZero();
        assertThat(never.reorderPoint()).isNull();

        ReplenishmentItem dead = item(list, P5);
        assertThat(dead.status()).isEqualTo("DEAD");
        assertThat(dead.coverWeeks()).isNull();
        assertThat(dead.suggestedQty()).isZero();
        assertThat(dead.wapeReason()).isEqualTo("NO_DEMAND");

        ReplenishmentItem steady = item(list, P1);
        assertThat(steady.wape()).isNotNull();
        assertThat(steady.wapeReason()).isNull();
        assertThat(steady.wapeQuality()).isEqualTo("GOOD");
        assertThat(steady.coverWeeks()).isNotNull();

        ReplenishmentDetail detail = views.detail(A, P3);
        assertThat(detail.calculation()).isNull();
        assertThat(detail.forecast()).isEmpty();
        assertThat(detail.backtest()).isEmpty();
        assertThat(detail.candidates()).isEmpty();
        assertThat(detail.baselineWape()).isNull();
        assertThat(detail.item().wapeReason()).isEqualTo("TOO_FEW_WEEKS");
    }

    @Test
    void excludedProductReadsAsExcludedWithItsReason() {
        fiveProducts();
        runs.runNightly(A);
        CLOCK.set(NOW.plusSeconds(60));
        runs.saveProductSettingsAndRun(A, P1, new ProductSettingsInput(null, true, null, 0L), ANNA);

        ReplenishmentItem p1 = item(views.list(A, null, null, null, null), P1);
        assertThat(p1.status()).isEqualTo("EXCLUDED");
        assertThat(p1.suggestedQty()).isZero();
        assertThat(p1.reorderPoint()).isNull();
        // the PRODUCT run is a partial run: the list header keeps naming the last full run
        assertThat(views.list(A, null, null, null, null).run().trigger()).isEqualTo("NIGHTLY");
        assertThat(views.item(A, P1).status()).isEqualTo("EXCLUDED");
        assertThat(views.item(A, UUID.randomUUID())).isNull();
    }

    @Test
    void wapeQualityThresholds() {
        assertThat(ReplenishmentViews.quality(null)).isNull();
        assertThat(ReplenishmentViews.quality(0.0)).isEqualTo("GOOD");
        assertThat(ReplenishmentViews.quality(0.20)).isEqualTo("GOOD");
        assertThat(ReplenishmentViews.quality(0.2001)).isEqualTo("MODERATE");
        assertThat(ReplenishmentViews.quality(0.50)).isEqualTo("MODERATE");
        assertThat(ReplenishmentViews.quality(0.5001)).isEqualTo("LOW");
    }

    @Test
    void inventoryDownDetailIs503() {
        fiveProducts();
        runs.runNightly(A);
        when(snapshots.snapshot(any())).thenThrow(new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE,
                HttpStatus.SERVICE_UNAVAILABLE, "inventory is unavailable"));

        assertThatThrownBy(() -> views.detail(A, P1)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo(ErrorCodes.DEPENDENCY_UNAVAILABLE);
        // the list needs no snapshot
        assertThat(views.list(A, null, null, null, null).items()).hasSize(5);
    }

    @Test
    void runsLimitClamped() {
        fiveProducts();
        for (int i = 0; i < 3; i++) {
            CLOCK.set(NOW.plusSeconds(60L * i));
            runs.runNightly(A);
        }
        assertThat(views.runs(A, 0)).hasSize(1);
        assertThat(views.runs(A, -5)).hasSize(1);
        assertThat(views.runs(A, 2)).hasSize(2);
        assertThat(views.runs(A, 1000)).hasSize(3);
        assertThat(views.runs(B, 20)).isEmpty();
        assertThat(views.runs(A, 20).get(0).trigger()).isEqualTo("NIGHTLY");
    }

    @Test
    void auditListsTheCompanysEntriesNewestFirstAndClampsTheLimit() {
        fiveProducts();
        productDim(A, P1);
        productDim(B, P1);
        settings.update(A, new SettingsInput("0.900", 2, 12, 90, 14, 0L), ANNA);
        settings.updateProduct(A, P1, new ProductSettingsInput(21, false, null, 0L), ANNA);
        settings.updateProduct(B, P1, new ProductSettingsInput(7, false, null, 0L), ANNA);

        List<AuditView> all = views.audit(A, null, 50);
        assertThat(all).hasSize(2);
        assertThat(all.get(0).action()).isEqualTo("PRODUCT_SETTINGS_UPDATED");
        assertThat(all.get(0).productId()).isEqualTo(P1.toString());
        assertThat(all.get(0).actorEmail()).isEqualTo("anna@firma.pl");
        assertThat(all.get(0).details()).containsKeys("before", "after");
        assertThat(all.get(1).action()).isEqualTo("SETTINGS_UPDATED");
        assertThat(all.get(1).productId()).isNull();
        assertThat(views.audit(A, P1, 50)).hasSize(1);
        assertThat(views.audit(A, P2, 50)).isEmpty();
        assertThat(views.audit(A, null, 0)).hasSize(1);
        assertThat(views.audit(A, null, 100000)).hasSize(2);
        List<String> ids = new ArrayList<>(views.audit(B, null, 50).stream().map(AuditView::id).toList());
        assertThat(ids).hasSize(1).doesNotContainAnyElementsOf(all.stream().map(AuditView::id).toList());
    }

    private static ProductStock withLevels(ProductStock p, Level... levels) {
        return new ProductStock(p.productId(), p.sku(), p.name(), p.baseUnit(), p.groupName(), p.status(), p.onHand(),
                p.reserved(), p.blocked(), p.available(), p.onOrder(), p.valueNet(), p.avgUnitCost(), p.ageing(),
                p.lastReceiptAt(), p.lastIssueAt(), List.of(levels), p.lastSupplier());
    }

    @Test
    void productAbsentFromTheLatestFullRunIsNotListed() {
        fiveProducts();
        runs.runNightly(A);
        assertThat(views.list(A, null, null, null, null).items()).hasSize(5);

        // P5 leaves the snapshot (archived without stock): the next full run has no row for it
        CLOCK.set(NOW.plusSeconds(120));
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 5), stock(P2, "P-2", 1000),
                stock(P3, "P-3", 3), stock(P4, "P-4", 50)));
        runs.runNightly(A);

        ReplenishmentList list = views.list(A, null, null, null, null);
        assertThat(list.items()).extracting(ReplenishmentItem::productId)
                .containsExactlyInAnyOrder(P1.toString(), P2.toString(), P3.toString(), P4.toString());
        assertThat(list.counts().values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(4);
        // its history stays reachable
        assertThat(views.detail(A, P5)).isNotNull();

        // a PRODUCT run overrides a product the full run holds
        CLOCK.set(NOW.plusSeconds(240));
        runs.saveProductSettingsAndRun(A, P1, new ProductSettingsInput(null, true, null, 0L), ANNA);
        ReplenishmentList after = views.list(A, null, null, null, null);
        assertThat(item(after, P1).status()).isEqualTo("EXCLUDED");
        assertThat(after.items()).hasSize(4);
    }

    @Test
    void detailReadsOnlyItsProductsSnapshot() {
        fiveProducts();
        runs.runNightly(A);
        org.mockito.Mockito.clearInvocations(snapshots);

        ReplenishmentDetail d = views.detail(A, P2);

        assertThat(d.item().productId()).isEqualTo(P2.toString());
        org.mockito.Mockito.verify(snapshots).snapshot(A, P2);
        org.mockito.Mockito.verify(snapshots, org.mockito.Mockito.never()).snapshot(A, P1);
    }
}
