package com.marianciuc.nexifly.billing.financing;

import java.time.Clock;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Daily 08:30 (Europe/Warsaw): agreements past their due date become OVERDUE (ShedLock, one instance). */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "billing.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class FinancingJobs {

    private final FinancingService service;
    private final Clock clock;

    @Scheduled(cron = "${billing.jobs.financing-overdue-cron:0 30 8 * * *}", zone = NexlifyTime.ZONE_ID)
    @SchedulerLock(name = "billing-financing-overdue", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void overdue() {
        log.info("financing overdue job: {} agreement(s) became OVERDUE", service.markOverdue(clock.instant()));
    }
}
