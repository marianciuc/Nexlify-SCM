package com.marianciuc.nexifly.integration.registry;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;

/** Crash recovery of registry checks (one replica at a time, ShedLock). */
public class RegistryCheckSweeper {

    private final RegistryCheckService service;
    private final IntegrationProperties.Registries cfg;

    public RegistryCheckSweeper(RegistryCheckService service, IntegrationProperties.Registries cfg) {
        this.service = service;
        this.cfg = cfg;
    }

    @Scheduled(fixedDelayString = "${nexlify.integration.registries.sweep-interval-ms:30000}",
            initialDelayString = "${nexlify.integration.registries.sweep-initial-delay-ms:20000}")
    @SchedulerLock(name = "integration-registry-check-sweeper", lockAtMostFor = "PT5M", lockAtLeastFor = "PT5S")
    public void sweep() {
        service.resumeStale(cfg.staleAfter());
    }
}
