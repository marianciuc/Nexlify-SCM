package com.marianciuc.nexifly.analytics.forecast.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.plan.AnalyticsEntitlements;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/**
 * Nightly recalculation (spec §5.11): only companies with {@code FORECAST} and a sale, PZ or marketplace order within
 * 400 days, one at a time (a failing company is logged and skipped), then retention: runs older than 400 days (results
 * cascade) and stock snapshots older than 2 years. 03:30 Warsaw, after the 03:00 risk scoring.
 */
@Slf4j
@Service
public class ForecastJob {

    static final Duration ACTIVITY_WINDOW = Duration.ofDays(400);
    static final Duration RUN_RETENTION = Duration.ofDays(400);
    static final int SNAPSHOT_RETENTION_YEARS = 2;

    private final ForecastRunService runs;
    private final AnalyticsEntitlements entitlements;
    private final ForecastDao dao;
    private final Clock clock;
    private final boolean enabled;

    public ForecastJob(ForecastRunService runs, AnalyticsEntitlements entitlements, ForecastDao dao, Clock clock,
                       @Value("${nexlify.analytics.forecast.enabled:true}") boolean enabled) {
        this.runs = runs;
        this.entitlements = entitlements;
        this.dao = dao;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${nexlify.analytics.forecast.cron:0 30 3 * * *}", zone = "Europe/Warsaw")
    @SchedulerLock(name = "analytics-forecast", lockAtMostFor = "PT30M")
    public void nightly() {
        if (!enabled) {
            log.info("nightly forecast skipped: nexlify.analytics.forecast.enabled=false");
            return;
        }
        runAll();
    }

    /** @return the number of companies recalculated successfully */
    public int runAll() {
        Instant now = clock.instant();
        Set<UUID> active = dao.companiesWithActivity(now.minus(ACTIVITY_WINDOW));
        List<UUID> companies = entitlements.companiesWithForecast().stream().filter(active::contains).toList();
        int ok = 0;
        for (UUID company : companies) {
            try {
                runs.runNightly(company);
                ok++;
            } catch (RuntimeException e) {
                log.warn("nightly forecast of company {} failed, continuing: {}", company, e.toString());
            }
        }
        int deletedRuns = dao.deleteRunsStartedBefore(now.minus(RUN_RETENTION));
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        int deletedSnapshots = dao.deleteSnapshotsBefore(today.minusYears(SNAPSHOT_RETENTION_YEARS));
        log.info("nightly forecast: {}/{} companies ok, {} old runs and {} old stock snapshots deleted", ok,
                companies.size(), deletedRuns, deletedSnapshots);
        return ok;
    }
}
