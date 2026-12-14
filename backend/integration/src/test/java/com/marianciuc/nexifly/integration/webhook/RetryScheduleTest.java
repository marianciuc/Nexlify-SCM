package com.marianciuc.nexifly.integration.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RetryScheduleTest {

    @Test
    void backoffFollowsSpecThenGoesDead() {
        assertThat(RetrySchedule.nextDelay(1, 8)).contains(Duration.ofMinutes(1));
        assertThat(RetrySchedule.nextDelay(2, 8)).contains(Duration.ofMinutes(5));
        assertThat(RetrySchedule.nextDelay(3, 8)).contains(Duration.ofMinutes(30));
        assertThat(RetrySchedule.nextDelay(4, 8)).contains(Duration.ofHours(2));
        assertThat(RetrySchedule.nextDelay(5, 8)).contains(Duration.ofHours(6));
        assertThat(RetrySchedule.nextDelay(7, 8)).contains(Duration.ofHours(6));
        assertThat(RetrySchedule.nextDelay(8, 8)).isEmpty();
        assertThat(RetrySchedule.nextDelay(3, 3)).isEmpty();
    }
}
