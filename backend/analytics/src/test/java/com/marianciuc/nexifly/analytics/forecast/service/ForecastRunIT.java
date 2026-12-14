package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao.LatestResult;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.RunView;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;

/** Decision 8: two transactions around the snapshot call, the 10-minute limit and what a run stores. */
class ForecastRunIT extends ForecastServiceItBase {

    @Autowired
    ForecastRunService runs;
    @Autowired
    ReplenishmentViews views;
    @Autowired
    ForecastDao dao;
    @Autowired
    TransactionTemplate txTemplate;

    UUID runningRun(String trigger, java.time.Duration age) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO forecast_runs (id, company_id, trigger, status, started_at, as_of_week, settings,
                                           requested_by_email)
                VALUES (?, ?, ?, 'RUNNING', ?, ?, '{}'::jsonb, 'anna@firma.pl')""", id, A, trigger,
                java.sql.Timestamp.from(NOW.minus(age)), AS_OF_WEEK);
        return id;
    }

    Map<String, Object> runRow(UUID id) {
        return jdbc.queryForMap("SELECT status, error, finished_at FROM forecast_runs WHERE id = ?", id);
    }

    @Test
    void staleRunningIsClosedAndNextRunProceeds() {
        stubSnapshot();
        UUID stale = runningRun("MANUAL", java.time.Duration.ofMinutes(31));

        assertThat(runs.runManual(A, ANNA).status()).isEqualTo("OK");

        assertThat(runRow(stale)).containsEntry("status", "FAILED").containsEntry("error", "STALE");
        assertThat(runRow(stale).get("finished_at")).isNotNull();
    }

    @Test
    void recentRunningStaysRunningAndCountsTowardTheLimit() {
        stubSnapshot();
        UUID recent = runningRun("MANUAL", java.time.Duration.ofMinutes(29));
        runs.runNightly(A);
        assertThat(runRow(recent)).containsEntry("status", "RUNNING").containsEntry("error", null);

        jdbc.update("DELETE FROM forecast_runs");
        UUID blocking = runningRun("MANUAL", java.time.Duration.ofMinutes(5));
        assertThatThrownBy(() -> runs.runManual(A, ANNA)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo("FORECAST_RUN_TOO_SOON");
        assertThat(runRow(blocking)).containsEntry("status", "RUNNING");
    }

    @Test
    void runListNeverReportsAStaleRowAsRunning() {
        UUID stale = runningRun("NIGHTLY", java.time.Duration.ofMinutes(31));
        UUID recent = runningRun("NIGHTLY", java.time.Duration.ofMinutes(1));

        assertThat(views.runs(A, 20)).extracting(RunView::id, RunView::status, RunView::error)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(recent.toString(), "RUNNING", null),
                        org.assertj.core.groups.Tuple.tuple(stale.toString(), "FAILED", "STALE"));
        assertThat(dao.run(A, stale, NOW.minus(ForecastRunService.STALE_AFTER)).orElseThrow().status())
                .isEqualTo("FAILED");
    }

    @Test
    void runInsideATransactionIsRefusedWithoutHttp() {
        stubSnapshot();

        assertThatThrownBy(() -> txTemplate.executeWithoutResult(s -> runs.runManual(A, ANNA)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(s -> runs.runNightly(A)))
                .isInstanceOf(IllegalStateException.class);

        verify(snapshots, never()).snapshot(any());
        assertThat(count("SELECT count(*) FROM forecast_runs")).isZero();
    }

    void stubSnapshot() {
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 30), stock(P2, "P-2", 4)));
    }

    static DomainException inventoryDown() {
        return new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                "inventory is unavailable");
    }

    @Test
    void manualRunStoresRunSnapshotAndResults() {
        weeklySales(A, P1, 12, 5);
        stubSnapshot();

        RunView run = runs.runManual(A, ANNA);

        assertThat(run.status()).isEqualTo("OK");
        assertThat(run.trigger()).isEqualTo("MANUAL");
        assertThat(run.products()).isEqualTo(2);
        assertThat(run.requestedByEmail()).isEqualTo("anna@firma.pl");
        assertThat(run.asOfWeek()).isEqualTo("2026-11-30");
        assertThat(run.finishedAt()).isNotNull();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM forecast_runs WHERE id = ?",
                UUID.fromString(run.id()));
        assertThat(row).containsEntry("company_id", A).containsEntry("status", "OK")
                .containsEntry("requested_by_id", ANNA.id()).containsEntry("requested_by_email", "anna@firma.pl");
        assertThat(row.get("snapshot_at")).isNotNull();
        assertThat(text("SELECT settings->>'serviceLevel' FROM forecast_runs")).isEqualTo("0.950");
        assertThat(count("SELECT count(*) FROM forecast_results WHERE run_id = ? AND company_id = ?",
                UUID.fromString(run.id()), A)).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM product_dim WHERE company_id = ?", A)).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM stock_snapshots WHERE company_id = ? AND snapshot_date = ?", A,
                LocalDate.of(2026, 12, 8))).isEqualTo(2);
        assertThat(text("SELECT action FROM forecast_audit WHERE company_id = ?", A)).isEqualTo("RUN_REQUESTED");
        assertThat(text("SELECT actor_email FROM forecast_audit WHERE company_id = ?", A)).isEqualTo("anna@firma.pl");
        assertThat(text("SELECT status FROM forecast_results WHERE product_id = ?", P2)).isEqualTo("NO_HISTORY");
        assertThat(views.runs(A, 20)).extracting(RunView::id).containsExactly(run.id());
    }

    @Test
    void inventoryDownMarksFailedAndRethrows503() {
        when(snapshots.snapshot(any())).thenThrow(inventoryDown());

        assertThatThrownBy(() -> runs.runManual(A, ANNA)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM forecast_runs WHERE company_id = ?", A);
        assertThat(row).containsEntry("status", "FAILED");
        assertThat((String) row.get("error")).contains("inventory is unavailable");
        assertThat(row.get("finished_at")).isNotNull();
        assertThat(count("SELECT count(*) FROM forecast_results")).isZero();
    }

    @Test
    void secondManualWithinTenMinutesIs409WithNextAllowedAt() {
        stubSnapshot();
        runs.runManual(A, ANNA);

        CLOCK.set(NOW.plusSeconds(5 * 60));
        assertThatThrownBy(() -> runs.runManual(A, ANNA)).isInstanceOf(DomainException.class).satisfies(e -> {
            DomainException d = (DomainException) e;
            assertThat(d.getCode()).isEqualTo("FORECAST_RUN_TOO_SOON");
            assertThat(d.getHttpStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(d.getProperties()).containsEntry("nextAllowedAt", "2026-12-08T10:10:00Z");
        });
        assertThat(count("SELECT count(*) FROM forecast_runs")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM forecast_audit")).isEqualTo(1);

        runs.runNightly(B);
        runs.runNightly(A);

        CLOCK.set(NOW.plusSeconds(10 * 60 + 1));
        assertThat(runs.runManual(A, ANNA).status()).isEqualTo("OK");
    }

    @Test
    void parallelManualRunsOnlyOneStarts() throws Exception {
        stubSnapshot();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<String>> results = List.of(pool.submit(() -> attempt(start)), pool.submit(() -> attempt(start)));
            start.countDown();
            List<String> outcomes = List.of(results.get(0).get(30, TimeUnit.SECONDS),
                    results.get(1).get(30, TimeUnit.SECONDS));
            assertThat(outcomes).containsExactlyInAnyOrder("OK", "FORECAST_RUN_TOO_SOON");
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("SELECT count(*) FROM forecast_runs")).isEqualTo(1);
    }

    private String attempt(CountDownLatch start) throws InterruptedException {
        start.await();
        try {
            return runs.runManual(A, ANNA).status();
        } catch (DomainException e) {
            return e.getCode();
        }
    }

    @Test
    void productRunKeepsOtherProductsLatest() {
        weeklySales(A, P1, 12, 5);
        stubSnapshot();
        RunView full = runs.runNightly(A);
        CLOCK.set(NOW.plusSeconds(60));
        RunView product = runs.run(A, RunTrigger.PRODUCT, P1, ANNA);

        assertThat(product.products()).isEqualTo(1);
        assertThat(text("SELECT scope_product_id::text FROM forecast_runs WHERE id = ?", UUID.fromString(product.id())))
                .isEqualTo(P1.toString());
        Map<java.util.UUID, String> latest = new java.util.HashMap<>();
        for (LatestResult r : dao.latestResults(A)) {
            latest.put(r.row().productId(), r.runId().toString());
        }
        assertThat(latest).containsEntry(P1, product.id()).containsEntry(P2, full.id());
        assertThat(dao.latestResult(A, P2)).get().extracting(LatestResult::runId)
                .isEqualTo(UUID.fromString(full.id()));
        assertThat(dao.latestResults(B)).isEmpty();
    }

    @Test
    void failedRunIsNeverLatest() {
        stubSnapshot();
        RunView ok = runs.runNightly(A);
        CLOCK.set(NOW.plusSeconds(60));
        when(snapshots.snapshot(eq(A))).thenThrow(inventoryDown());
        assertThatThrownBy(() -> runs.runNightly(A)).isInstanceOf(DomainException.class);

        assertThat(dao.latestResults(A)).extracting(LatestResult::runId).containsOnly(UUID.fromString(ok.id()));
        assertThat(views.runs(A, 20)).extracting(RunView::status).containsExactly("FAILED", "OK");
    }

    @Test
    void noHttpInsideTransaction() {
        AtomicBoolean called = new AtomicBoolean();
        when(snapshots.snapshot(any())).thenAnswer(inv -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            called.set(true);
            return snap(stock(P1, "P-1", 3));
        });

        runs.runManual(A, ANNA);
        runs.saveProductSettingsAndRun(A, P1,
                new com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsInput(7, false, null,
                        0L), ANNA);

        assertThat(called).isTrue();
        assertThat(count("SELECT count(*) FROM forecast_runs WHERE status = 'OK'")).isEqualTo(2);
    }

    @Test
    void productRunFetchesOnlyItsProductAndIsLimitedPerProduct() {
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 3), stock(P2, "P-2", 4)));
        runs.runNightly(A);   // the products are known after a full run
        com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsInput in =
                new com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsInput(7, false, null,
                        0L);

        runs.saveProductSettingsAndRun(A, P1, in, ANNA);
        verify(snapshots).snapshot(A, P1);
        verify(snapshots, never()).snapshot(A, P2);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM forecast_results r JOIN forecast_runs f ON f.id = r.run_id "
                        + "WHERE f.trigger = 'PRODUCT'", Integer.class)).isEqualTo(1);

        // the same product again inside a minute: 409, nothing saved, no run row, no inventory call
        CLOCK.set(NOW.plusSeconds(30));
        assertThatThrownBy(() -> runs.saveProductSettingsAndRun(A, P1,
                new com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsInput(9, false, null,
                        1L), ANNA))
                .isInstanceOf(DomainException.class)
                .satisfies(e -> {
                    DomainException d = (DomainException) e;
                    assertThat(d.getCode()).isEqualTo(ForecastErrors.FORECAST_RUN_TOO_SOON);
                    assertThat(d.getHttpStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(d.getProperties()).containsKey("nextAllowedAt");
                });
        assertThat(jdbc.queryForObject("SELECT lead_time_days FROM forecast_product_settings WHERE product_id = ?",
                Integer.class, P1)).isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM forecast_runs WHERE trigger = 'PRODUCT'",
                Integer.class)).isEqualTo(1);

        // another product is not held back, and after a minute the first one is free again
        runs.saveProductSettingsAndRun(A, P2, in, ANNA);
        CLOCK.set(NOW.plusSeconds(61));
        runs.saveProductSettingsAndRun(A, P1,
                new com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsInput(9, false, null,
                        1L), ANNA);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM forecast_runs WHERE trigger = 'PRODUCT'",
                Integer.class)).isEqualTo(3);
    }
}
