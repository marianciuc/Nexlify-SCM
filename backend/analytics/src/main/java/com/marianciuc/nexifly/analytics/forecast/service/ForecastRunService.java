package com.marianciuc.nexifly.analytics.forecast.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.marianciuc.nexifly.analytics.forecast.domain.ForecastWeeks;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshotClient;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.query.ResultRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsInput;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsSaved;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.RunView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsInput;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsSaved;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsView;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;

/**
 * Forecast runs (plan decision 8). Transaction 1: the company's advisory lock, the 10-minute limit of MANUAL and
 * SETTINGS runs, the RUNNING row. Then the inventory snapshot over HTTP, outside any transaction. Transaction 2: the
 * snapshot's history rows, the results and OK. Any failure after transaction 1 marks the run FAILED in its own
 * transaction and is rethrown.
 */
@Slf4j
@Service
public class ForecastRunService {

    /** Minimum distance between two MANUAL/SETTINGS runs of a company. */
    public static final Duration LIMIT = Duration.ofMinutes(10);
    /** Minimum distance between two PRODUCT runs of one product. */
    public static final Duration PRODUCT_LIMIT = Duration.ofMinutes(1);
    /** A RUNNING run older than this was interrupted (crash, kill) and is closed as FAILED / STALE. */
    public static final Duration STALE_AFTER = Duration.ofMinutes(30);

    private final ForecastDao dao;
    private final ForecastSettingsService settings;
    private final ForecastCalculator calculator;
    private final ForecastAudit audit;
    private final InventorySnapshotClient inventory;
    private final SnapshotStore snapshotStore;
    private final ReplenishmentViews views;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Clock clock;

    public ForecastRunService(ForecastDao dao, ForecastSettingsService settings, ForecastCalculator calculator,
                              ForecastAudit audit, InventorySnapshotClient inventory, SnapshotStore snapshotStore,
                              ReplenishmentViews views, PlatformTransactionManager txManager, JsonMapper json,
                              Clock clock) {
        this.dao = dao;
        this.settings = settings;
        this.calculator = calculator;
        this.audit = audit;
        this.inventory = inventory;
        this.snapshotStore = snapshotStore;
        this.views = views;
        this.tx = new TransactionTemplate(txManager);
        this.json = json;
        this.clock = clock;
    }

    /** "Przelicz teraz": 409 {@code FORECAST_RUN_TOO_SOON} (property {@code nextAllowedAt}) inside the limit. */
    public RunView runManual(UUID companyId, Actor actor) {
        return run(companyId, RunTrigger.MANUAL, null, actor);
    }

    public RunView runNightly(UUID companyId) {
        return run(companyId, RunTrigger.NIGHTLY, null, Actor.SYSTEM);
    }

    /** Settings are saved first; a run blocked by the limit is reported as deferred, not as an error. */
    public SettingsSaved saveSettingsAndRun(UUID companyId, SettingsInput in, Actor actor) {
        SettingsView saved = settings.update(companyId, in, actor);
        try {
            return new SettingsSaved(saved, run(companyId, RunTrigger.SETTINGS, null, actor), false, null);
        } catch (DomainException e) {
            if (!ForecastErrors.FORECAST_RUN_TOO_SOON.equals(e.getCode())) {
                throw e;
            }
            return new SettingsSaved(saved, null, true, (String) e.getProperties().get("nextAllowedAt"));
        }
    }

    /**
     * Product settings saved, then a PRODUCT run of that product only (at most one a minute per product, checked
     * before anything is saved: 409 {@code FORECAST_RUN_TOO_SOON}); the answer carries the product's recalculated item
     * (null when it has no result).
     */
    public ProductSettingsSaved saveProductSettingsAndRun(UUID companyId, UUID productId, ProductSettingsInput in,
                                                          Actor actor) {
        dao.lastProductRunStart(companyId, productId).map(last -> last.plus(PRODUCT_LIMIT))
                .filter(clock.instant()::isBefore)
                .ifPresent(next -> {
                    throw ForecastErrors.productRunTooSoon(next);
                });
        ProductSettingsView saved = settings.updateProduct(companyId, productId, in, actor);
        run(companyId, RunTrigger.PRODUCT, productId, actor);
        return new ProductSettingsSaved(saved, views.item(companyId, productId));
    }

    /**
     * @throws IllegalStateException when called inside a transaction: the snapshot HTTP call must never run inside
     *                               one, and the FAILED mark must not roll back with the caller's transaction
     */
    public RunView run(UUID companyId, RunTrigger trigger, UUID scopeProductId, Actor actor) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A forecast run must not be started inside a transaction");
        }
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        LocalDate asOfWeek = ForecastWeeks.lastCompleteWeek(today);
        UUID runId = UUID.randomUUID();
        SettingsSnapshot snapshotSettings = tx.execute(status -> {
            dao.lockCompany(companyId);
            Instant now = clock.instant();
            dao.closeStaleRuns(companyId, now.minus(STALE_AFTER), now);
            if (trigger == RunTrigger.PRODUCT) {
                dao.lastProductRunStart(companyId, scopeProductId).map(last -> last.plus(PRODUCT_LIMIT))
                        .filter(now::isBefore)
                        .ifPresent(next -> {
                            throw ForecastErrors.productRunTooSoon(next);
                        });
            }
            if (trigger.limited()) {
                dao.lastLimitedRunStart(companyId).map(last -> last.plus(LIMIT))
                        .filter(now::isBefore)
                        .ifPresent(next -> {
                            throw ForecastErrors.runTooSoon(next);
                        });
            }
            SettingsSnapshot s = settings.snapshot(companyId);
            dao.insertRun(runId, companyId, trigger.name(), scopeProductId, now, asOfWeek,
                    json.writeValueAsString(s.toMap()), actor.id(), actor.email());
            if (trigger == RunTrigger.MANUAL) {
                audit.record(companyId, actor, ForecastAudit.RUN_REQUESTED, null, Map.of("runId", runId.toString()));
            }
            return s;
        });
        try {
            InventorySnapshot snapshot = scopeProductId == null ? inventory.snapshot(companyId)
                    : inventory.snapshot(companyId, scopeProductId);
            tx.executeWithoutResult(status -> {
                snapshotStore.save(companyId, snapshot, today);
                List<ResultRow> rows = calculator.compute(companyId, snapshot, snapshotSettings,
                        settings.productSettings(companyId), today,
                        scopeProductId == null ? null : Set.of(scopeProductId));
                dao.insertResults(runId, rows);
                dao.finishRun(runId, clock.instant(), snapshot.asOf(), rows.size());
            });
        } catch (RuntimeException | Error e) {
            log.warn("forecast run {} of company {} failed: {}", runId, companyId, e.toString());
            String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            try {
                tx.executeWithoutResult(status -> dao.failRun(runId, clock.instant(), error));
            } catch (RuntimeException markFailed) {
                e.addSuppressed(markFailed);
            }
            throw e;
        }
        return dao.run(companyId, runId, clock.instant().minus(STALE_AFTER)).orElseThrow();
    }
}
