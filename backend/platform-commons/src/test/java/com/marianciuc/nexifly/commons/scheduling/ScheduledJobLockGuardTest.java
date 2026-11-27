package com.marianciuc.nexifly.commons.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.marianciuc.nexifly.commons.test.ScheduledJobLockGuard;
import org.junit.jupiter.api.Test;

class ScheduledJobLockGuardTest {

    @Test
    void commonsJobsAreLocked() { // the outbox relay is under ShedLock "outbox-relay"
        assertThat(ScheduledJobLockGuard.assertAllScheduledJobsLocked("com.marianciuc.nexifly.commons.messaging"))
                .contains("OutboxRelay#scheduledRelay");
    }

    @Test
    void lockedAndSkipLockedJobsPass() {
        assertThat(ScheduledJobLockGuard.assertAllScheduledJobsLocked(
                "com.marianciuc.nexifly.commons.scheduling.fixtures.good"))
                .containsExactlyInAnyOrder("GoodJobs#nightly", "GoodJobs#worker");
    }

    @Test
    void unlockedZonelessDuplicateAndPrimitiveJobsFail() {
        assertThatThrownBy(() -> ScheduledJobLockGuard.assertAllScheduledJobsLocked(
                "com.marianciuc.nexifly.commons.scheduling.fixtures.bad"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("BadJobs#unlocked: @Scheduled without @SchedulerLock")
                .hasMessageContaining("BadJobs#cronWithoutZone: cron \"0 0 3 * * *\" without an explicit zone")
                .hasMessageContaining("lock name \"bad-dup\" already used")
                .hasMessageContaining("cannot proxy a method returning a primitive");
    }
}
