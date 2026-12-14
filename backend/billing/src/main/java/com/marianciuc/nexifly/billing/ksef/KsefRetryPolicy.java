package com.marianciuc.nexifly.billing.ksef;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * When to try a KSeF submission again (plan decision 13, pure): a pause of {@code min(2^(attempts−1), 60)} minutes,
 * or KSeF's {@code Retry-After} when that is longer. Without an invoice reference from KSeF the submission gives up
 * {@link #GIVE_UP_AFTER} after its first attempt; once KSeF holds the invoice it never gives up (polling continues at
 * the 60-minute cap until a final status).
 */
public final class KsefRetryPolicy {

    /** Without an invoice reference, nothing is tried after this long since the first attempt. */
    public static final Duration GIVE_UP_AFTER = Duration.ofHours(24);
    /** Longest pause between two attempts. */
    public static final Duration MAX_PAUSE = Duration.ofMinutes(60);
    /** 2^6 = 64 minutes is already above the cap. */
    private static final int CAPPED_FROM = 7;

    private KsefRetryPolicy() {
    }

    /**
     * @param attempts        attempts made so far, this one included (≥ 1; smaller values count as 1)
     * @param firstAttemptAt  the first attempt of the submission (null: none yet, never gives up)
     * @param retryAfter      KSeF's {@code Retry-After}, null when it sent none
     * @param ksefHasInvoice  whether KSeF gave the document an invoice reference
     * @return when to try again; empty = give up
     */
    public static Optional<Instant> next(int attempts, Instant firstAttemptAt, Instant now, Duration retryAfter,
                                         boolean ksefHasInvoice) {
        if (!ksefHasInvoice && firstAttemptAt != null && !now.isBefore(firstAttemptAt.plus(GIVE_UP_AFTER))) {
            return Optional.empty();
        }
        Duration pause = pause(attempts);
        if (retryAfter != null && retryAfter.compareTo(pause) > 0) {
            pause = retryAfter;
        }
        return Optional.of(now.plus(pause));
    }

    /** {@code min(2^(attempts−1), 60)} minutes. */
    public static Duration pause(int attempts) {
        int a = Math.max(1, attempts);
        if (a >= CAPPED_FROM) {
            return MAX_PAUSE;
        }
        return Duration.ofMinutes(Math.min(1L << (a - 1), MAX_PAUSE.toMinutes()));
    }
}
