package com.marianciuc.nexifly.inventory.mixup;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Nightly run of the movement-anomaly rules (default 03:15 Europe/Warsaw). One instance runs it (ShedLock). Each
 * company is a transaction of its own inside {@link MovementAnomalyRules#run}: one failing company does not stop the
 * others.
 */
@Slf4j
@Component
public class MovementAnomalyJob {

    private final MovementAnomalyRules rules;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public MovementAnomalyJob(MovementAnomalyRules rules, JdbcTemplate jdbc, Clock clock) {
        this.rules = rules;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Scheduled(cron = "${inventory.mixup.cron:0 15 3 * * *}", zone = "Europe/Warsaw")
    @SchedulerLock(name = "inventory-mixup-anomalies", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void run() {
        long started = System.nanoTime();
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        List<UUID> companies = jdbc.queryForList(
                "SELECT DISTINCT owner_company_id FROM warehouses WHERE active", UUID.class);
        int created = 0;
        int failed = 0;
        for (UUID company : companies) {
            try {
                created += rules.run(company, today);
            } catch (RuntimeException e) {
                failed++;
                log.warn("Mix-up anomaly rules failed for company {}: {}", company, e.getMessage(), e);
            }
        }
        log.info("Mix-up anomaly rules: {} new hints, {} companies, {} failed, {} ms", created, companies.size(), failed,
                (System.nanoTime() - started) / 1_000_000);
    }
}
