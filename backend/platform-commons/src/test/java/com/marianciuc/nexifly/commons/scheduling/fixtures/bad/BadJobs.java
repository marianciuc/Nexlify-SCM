package com.marianciuc.nexifly.commons.scheduling.fixtures.bad;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;

public class BadJobs {

    @Scheduled(fixedDelay = 1000)
    public void unlocked() {
    }

    @Scheduled(cron = "0 0 3 * * *")
    @SchedulerLock(name = "bad-dup", lockAtMostFor = "PT1M")
    public void cronWithoutZone() {
    }

    @Scheduled(fixedDelay = 5000)
    @SchedulerLock(name = "bad-dup", lockAtMostFor = "PT1M")
    public int duplicateNameAndPrimitive() {
        return 0;
    }
}
