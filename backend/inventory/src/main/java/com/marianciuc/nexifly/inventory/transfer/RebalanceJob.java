package com.marianciuc.nexifly.inventory.transfer;

import java.util.List;
import java.util.UUID;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Daily rebalancing signal at 16:30 Europe/Warsaw, after the D+1 plan is approved (vault 39 §4.1). One instance runs
 * it: a transaction-scoped advisory lock replaces ShedLock (not on this module's compile classpath).
 */
@Slf4j
@Component
public class RebalanceJob {

    private static final long LOCK_KEY = 0x5245424CL; // "REBL"

    private final RebalanceService service;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public RebalanceJob(RebalanceService service, JdbcTemplate jdbc, TransactionTemplate tx) {
        this.service = service;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    @Scheduled(cron = "${inventory.rebalance.cron:0 30 16 * * *}", zone = "Europe/Warsaw")
    public void run() {
        tx.executeWithoutResult(status -> {
            Boolean locked = jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, LOCK_KEY);
            if (!Boolean.TRUE.equals(locked)) {
                return;
            }
            List<UUID> companies = jdbc.queryForList("""
                    SELECT owner_company_id FROM warehouses WHERE active GROUP BY owner_company_id HAVING COUNT(*) >= 2
                    """, UUID.class);
            int total = 0;
            for (UUID company : companies) {
                try {
                    total += service.generate(company);
                } catch (RuntimeException e) {
                    log.warn("Rebalancing failed for {}: {}", company, e.getMessage());
                    throw e;
                }
            }
            log.info("Rebalancing: {} new proposals for {} sellers", total, companies.size());
        });
    }
}
