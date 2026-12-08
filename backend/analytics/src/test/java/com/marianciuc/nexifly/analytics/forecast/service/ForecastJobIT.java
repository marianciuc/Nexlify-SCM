package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;

/** Spec 5.11: the nightly job's company list, failure isolation, retention and the off switch. */
class ForecastJobIT extends ForecastServiceItBase {

    static final UUID C = UUID.fromString("00000000-0000-0000-0000-00000000c0c3");
    static final UUID D = UUID.fromString("00000000-0000-0000-0000-00000000c0d4");

    @Autowired
    ForecastJob job;

    @Test
    void onlyForecastCompaniesWithActivity() {
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 3)));
        forecastPlan(A);                                         // Pro, a direct sale 20 days ago
        sale(A, P1, NOW.minus(Duration.ofDays(20)), 1);
        startPlan(B);                                            // START with activity
        sale(B, P1, NOW.minus(Duration.ofDays(20)), 1);
        forecastPlan(C);                                         // Pro, activity only 500 days ago
        sale(C, P1, NOW.minus(Duration.ofDays(500)), 1);
        forecastPlan(D);                                         // Pro, a marketplace order only
        marketOrder(D, NOW.minus(Duration.ofDays(30)), "COMPLETED", null, 1, "off-x");
        UUID e = UUID.fromString("00000000-0000-0000-0000-00000000c0e5");
        forecastPlan(e);                                         // Pro, a PZ only
        receipt(e, P1, SUPPLIER, "Agro", UUID.randomUUID(), NOW.minus(Duration.ofDays(40)),
                NOW.minus(Duration.ofDays(30)), 5);

        assertThat(job.runAll()).isEqualTo(3);

        assertThat(jdbc.queryForList("SELECT company_id FROM forecast_runs ORDER BY company_id", UUID.class))
                .containsExactly(A, D, e);
        assertThat(jdbc.queryForList("SELECT DISTINCT trigger || '/' || requested_by_email FROM forecast_runs",
                String.class)).containsExactly("NIGHTLY/system");
        assertThat(count("SELECT count(*) FROM forecast_runs WHERE requested_by_id IS NOT NULL")).isZero();
        verify(snapshots, never()).snapshot(B);
        verify(snapshots, never()).snapshot(C);
    }

    @Test
    void oneCompanyFailingDoesNotStopOthers() {
        forecastPlan(A);
        forecastPlan(B);
        sale(A, P1, NOW.minus(Duration.ofDays(3)), 1);
        sale(B, P1, NOW.minus(Duration.ofDays(3)), 1);
        when(snapshots.snapshot(eq(A))).thenThrow(new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE,
                HttpStatus.SERVICE_UNAVAILABLE, "inventory is unavailable"));
        when(snapshots.snapshot(eq(B))).thenReturn(snap(stock(P1, "P-1", 3)));

        assertThat(job.runAll()).isEqualTo(1);

        assertThat(text("SELECT status FROM forecast_runs WHERE company_id = ?", A)).isEqualTo("FAILED");
        assertThat(text("SELECT status FROM forecast_runs WHERE company_id = ?", B)).isEqualTo("OK");
    }

    @Test
    void retentionDeletesOldRunsAndSnapshots() {
        UUID old = oldRun(401);
        UUID kept = oldRun(399);
        snapshotRow(LocalDate.of(2024, 12, 7));
        snapshotRow(LocalDate.of(2024, 12, 9));

        assertThat(job.runAll()).isZero();

        assertThat(jdbc.queryForList("SELECT id FROM forecast_runs", UUID.class)).containsExactly(kept);
        assertThat(count("SELECT count(*) FROM forecast_results WHERE run_id = ?", old)).isZero();
        assertThat(count("SELECT count(*) FROM forecast_results WHERE run_id = ?", kept)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT snapshot_date::text FROM stock_snapshots", String.class))
                .containsExactly("2024-12-09");
    }

    @Test
    void disabledPropertySkips() {
        forecastPlan(A);
        sale(A, P1, NOW.minus(Duration.ofDays(3)), 1);
        UUID old = oldRun(401);

        job.nightly();

        verify(snapshots, never()).snapshot(any());
        assertThat(jdbc.queryForList("SELECT id FROM forecast_runs", UUID.class)).containsExactly(old);
    }

    private UUID oldRun(int daysAgo) {
        UUID id = UUID.randomUUID();
        Timestamp at = Timestamp.from(NOW.minus(Duration.ofDays(daysAgo)));
        jdbc.update("""
                INSERT INTO forecast_runs (id, company_id, trigger, status, started_at, finished_at, as_of_week,
                                           settings, requested_by_email)
                VALUES (?, ?, 'NIGHTLY', 'OK', ?, ?, ?, '{}'::jsonb, 'system')""", id, A, at, at,
                LocalDate.of(2025, 11, 3));
        jdbc.update("""
                INSERT INTO forecast_results (run_id, company_id, product_id, status, history_weeks)
                VALUES (?, ?, ?, 'OK', 10)""", id, A, P1);
        return id;
    }

    private void snapshotRow(LocalDate day) {
        jdbc.update("""
                INSERT INTO stock_snapshots (company_id, product_id, snapshot_date, on_hand, available, on_order,
                                             value_net)
                VALUES (?, ?, ?, 1, 1, 0, 1.00)""", A, P1, day);
    }
}
