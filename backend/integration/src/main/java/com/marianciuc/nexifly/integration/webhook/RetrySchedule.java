package com.marianciuc.nexifly.integration.webhook;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** Delivery backoff 1 → 5 → 30 min → 2 → 6 h (spec 24 §6), repeated at 6 h up to {@code maxAttempts}, then DEAD. */
public final class RetrySchedule {

    static final List<Duration> DELAYS = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30),
            Duration.ofHours(2), Duration.ofHours(6));

    private RetrySchedule() {
    }

    /**
     * @param failedAttempt number of the attempt that just failed (1-based)
     * @return wait before the next attempt, empty when the delivery is DEAD
     */
    public static Optional<Duration> nextDelay(int failedAttempt, int maxAttempts) {
        if (failedAttempt >= maxAttempts) {
            return Optional.empty();
        }
        int index = Math.max(0, Math.min(failedAttempt - 1, DELAYS.size() - 1));
        return Optional.of(DELAYS.get(index));
    }
}
