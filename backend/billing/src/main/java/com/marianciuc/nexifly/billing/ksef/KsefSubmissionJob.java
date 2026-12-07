package com.marianciuc.nexifly.billing.ksef;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends issued invoices to KSeF and polls their statuses and UPOs ({@link KsefSubmissionProcessor}), one instance at
 * a time (ShedLock, ADR-019). Skipped with {@code billing.ksef.mode=off}. A run stops taking new work after 8 minutes,
 * inside {@code lockAtMostFor}; with nothing due it is one indexed query (the local stand runs it every 5 s).
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "billing.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class KsefSubmissionJob {

    private final KsefSubmissionProcessor processor;
    private final KsefProperties properties;

    @Scheduled(fixedDelayString = "${billing.ksef.job-delay:30s}", initialDelayString = "20s")
    @SchedulerLock(name = "billing-ksef-submissions", lockAtMostFor = "PT10M")
    public void run() {
        if (properties.off()) {
            return;
        }
        KsefSubmissionProcessor.Run run = processor.runOnce();
        if (run.polled() + run.sent() > 0) {
            log.info("KSeF job: {} polled, {} sent", run.polled(), run.sent());
        }
    }
}
