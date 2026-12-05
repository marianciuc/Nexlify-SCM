package com.marianciuc.nexifly.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.marianciuc.nexifly.commons.test.ScheduledJobLockGuard;
import org.junit.jupiter.api.Test;

/** BL-16 / ADR-019: every @Scheduled job is under ShedLock or an explicit SKIP LOCKED worker; cron has a zone. */
class ScheduledJobsLockTest {

    @Test
    void everyScheduledJobIsLockedOrSkipLocked() {
        assertThat(ScheduledJobLockGuard.assertAllScheduledJobsLocked("com.marianciuc.nexifly.users"))
                .contains("EntitlementsPublisher#scheduled");
    }
}
