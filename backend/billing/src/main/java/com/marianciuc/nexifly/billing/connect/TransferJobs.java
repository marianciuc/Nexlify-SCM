package com.marianciuc.nexifly.billing.connect;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Retries seller transfers / reversals that waited for the account or failed transiently (ShedLock, one instance). */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "billing.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class TransferJobs {

    private final TransferService transfers;

    @Scheduled(fixedDelayString = "${billing.jobs.transfer-dispatch-delay:60s}", initialDelayString = "45s")
    @SchedulerLock(name = "billing-transfer-dispatch", lockAtMostFor = "PT5M")
    public void dispatch() {
        int n = transfers.dispatchPending();
        if (n > 0) {
            log.info("dispatched {} seller transfer(s)/reversal(s)", n);
        }
    }
}
