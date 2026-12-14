package com.marianciuc.nexifly.commons.scheduling.fixtures.good;

import com.marianciuc.nexifly.commons.scheduling.SkipLockedJob;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;

public class GoodJobs {

    @Scheduled(cron = "0 0 3 * * *", zone = "Europe/Warsaw")
    @SchedulerLock(name = "good-nightly", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void nightly() {
    }

    @Scheduled(fixedDelay = 1000)
    @SkipLockedJob("rows claimed FOR UPDATE SKIP LOCKED")
    public void worker() {
    }
}
