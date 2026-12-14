package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.query.ResultRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.RunView;

/** Demand series of both channels, the snapshot's product set, the running week and stable stored JSON. */
class ForecastCalculatorIT extends ForecastServiceItBase {

    static final LocalDate WEEK = LocalDate.of(2026, 11, 16);

    @Autowired
    ForecastDao dao;
    @Autowired
    ForecastCalculator calculator;
    @Autowired
    ForecastRunService runs;

    Map<LocalDate, double[]> demand(UUID company, UUID product) {
        return dao.weeklyDemand(company, Set.of(product), AS_OF_WEEK.minusWeeks(155), AS_OF_WEEK)
                .getOrDefault(product, Map.of());
    }

    List<ResultRow> compute(UUID company, Set<UUID> only, com.marianciuc.nexifly.analytics.forecast.inventory
            .InventorySnapshot s) {
        return calculator.compute(company, s, SettingsSnapshot.DEFAULTS, Map.of(), LocalDate.of(2026, 12, 8), only);
    }

    @Test
    void marketDemandOnlyOfThisSeller() {
        marketOrder(A, midWeek(WEEK), "COMPLETED", null, 5, P1.toString());
        marketOrder(B, midWeek(WEEK), "COMPLETED", null, 7, P1.toString());

        assertThat(demand(A, P1)).containsOnlyKeys(WEEK);
        assertThat(demand(A, P1).get(WEEK)).containsExactly(0.0, 5.0);
        assertThat(demand(B, P1).get(WEEK)).containsExactly(0.0, 7.0);
    }

    @Test
    void nonUuidOfferIdIgnored() {
        marketOrder(A, midWeek(WEEK), "COMPLETED", null, 3, "off-agro-jablka-15", P1.toString());

        Map<UUID, Map<LocalDate, double[]>> all =
                dao.weeklyDemand(A, Set.of(P1, P2), AS_OF_WEEK.minusWeeks(155), AS_OF_WEEK);
        assertThat(all).containsOnlyKeys(P1);
        assertThat(all.get(P1).get(WEEK)).containsExactly(0.0, 3.0);
    }

    @Test
    void cancelledMarketOrdersIgnored() {
        marketOrder(A, midWeek(WEEK), "CANCELLED", null, 1, P1.toString());
        marketOrder(A, midWeek(WEEK), "REJECTED", null, 2, P1.toString());
        marketOrder(A, midWeek(WEEK), "COMPLETED", midWeek(WEEK).plusSeconds(60), 4, P1.toString());
        marketOrder(A, midWeek(WEEK), "SHIPPED", null, 8, P1.toString());

        assertThat(demand(A, P1).get(WEEK)).containsExactly(0.0, 8.0);
    }

    @Test
    void reversedDirectLinesIgnored() {
        sale(A, P1, midWeek(WEEK), 6);
        reversedSale(A, P1, midWeek(WEEK), 50);

        assertThat(demand(A, P1).get(WEEK)).containsExactly(6.0, 0.0);
    }

    @Test
    void productsOutsideSnapshotAbsent() {
        weeklySales(A, P1, 10, 5);
        weeklySales(A, P2, 10, 5);

        List<ResultRow> rows = compute(A, null, snap(stock(P1, "P-1", 20)));

        assertThat(rows).extracting(ResultRow::productId).containsExactly(P1);
        assertThat(compute(A, Set.of(P2), snap(stock(P1, "P-1", 20), stock(P2, "P-2", 3))))
                .extracting(ResultRow::productId).containsExactly(P2);
    }

    @Test
    void bothChannelsSumPerWeek() {
        sale(A, P1, midWeek(WEEK), 3);
        marketOrder(A, midWeek(WEEK), "COMPLETED", null, 4, P1.toString());

        assertThat(demand(A, P1).get(WEEK)).containsExactly(3.0, 4.0);
        ResultRow row = compute(A, null, snap(stock(P1, "P-1", 20))).getFirst();
        assertThat(row.sold26w()).isEqualTo(7);
        assertThat(row.historyWeeks()).isEqualTo(3);
        assertThat(row.status()).isEqualTo("NO_HISTORY");
        assertThat(row.reorderPoint()).isNull();
        assertThat(row.suggestedQty()).isZero();
    }

    @Test
    void runOnMondayAfterMidnightExcludesTheNewWeek() {
        CLOCK.set(Instant.parse("2026-12-06T23:10:00Z"));
        weeklySales(A, P1, 12, 10);
        sale(A, P1, Instant.parse("2026-12-06T23:05:00Z"), 100);
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 500)));

        RunView run = runs.runNightly(A);

        assertThat(run.asOfWeek()).isEqualTo("2026-11-30");
        assertThat(jdbc.queryForObject("SELECT as_of_week FROM forecast_runs", Date.class).toLocalDate())
                .isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(jdbc.queryForObject("SELECT sold_26w FROM forecast_results", Integer.class)).isEqualTo(120);
        assertThat(jdbc.queryForObject("SELECT history_weeks FROM forecast_results", Integer.class)).isEqualTo(12);
        assertThat(jdbc.queryForObject("SELECT velocity_4w FROM forecast_results", Double.class)).isEqualTo(10.0);
    }

    @Test
    void zeroAvailableDayFeedsTooLittle() {
        weeklySales(A, P1, 20, 10);
        weeklySales(A, P2, 20, 10);
        jdbc.update("""
                INSERT INTO stock_snapshots (company_id, product_id, snapshot_date, on_hand, available, on_order,
                                             value_net)
                VALUES (?, ?, ?, 0, 0, 0, 0)""", A, P1, LocalDate.of(2026, 10, 1));

        List<ResultRow> rows = compute(A, null, snap(stock(P1, "P-1", 60), stock(P2, "P-2", 60)));

        ResultRow p1 = rows.stream().filter(r -> r.productId().equals(P1)).findFirst().orElseThrow();
        ResultRow p2 = rows.stream().filter(r -> r.productId().equals(P2)).findFirst().orElseThrow();
        assertThat(p1.status()).isEqualTo(p2.status()).isNotEqualTo("ORDER_NOW");
        assertThat(p1.purchased26w()).isZero();
        assertThat(p1.sold26w()).isEqualTo(200);
        assertThat(p1.purchaseVerdict()).isEqualTo("TOO_LITTLE");
        assertThat(p2.purchaseVerdict()).isEqualTo("BALANCED");
    }

    @Test
    void jsonIsStableAcrossRuns() {
        weeklySales(A, P1, 30, 7);
        sale(A, P1, midWeek(AS_OF_WEEK.minusWeeks(3)), 9);
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 25)));

        RunView first = runs.runNightly(A);
        RunView second = runs.runNightly(A);

        for (String column : List.of("forecast", "backtest", "candidates")) {
            String a = text("SELECT " + column + "::text FROM forecast_results WHERE run_id = ?",
                    UUID.fromString(first.id()));
            String b = text("SELECT " + column + "::text FROM forecast_results WHERE run_id = ?",
                    UUID.fromString(second.id()));
            assertThat(a).isNotBlank().isEqualTo(b);
        }
        assertThat(text("SELECT forecast::text FROM forecast_results WHERE run_id = ?", UUID.fromString(first.id())))
                .contains("\"week\": \"2026-12-07\"").contains("lo80").contains("hi80");
        assertThat(text("SELECT candidates::text FROM forecast_results WHERE run_id = ?", UUID.fromString(first.id())))
                .contains("\"method\": \"MA4\"").contains("sigmaE");
        assertThat(count("SELECT jsonb_array_length(forecast) FROM forecast_results WHERE run_id = ?",
                UUID.fromString(first.id()))).isEqualTo(12);
    }
}
