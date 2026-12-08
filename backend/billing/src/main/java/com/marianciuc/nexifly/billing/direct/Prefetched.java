package com.marianciuc.nexifly.billing.direct;

import java.util.function.Supplier;

/**
 * An answer of another service (inventory's order snapshot, users' company profile) asked <b>before</b> the company
 * lock (WS-4 plan decision 3: no HTTP call while a money lock is held). A failure is kept and thrown where the value is
 * first needed, so the order of the checks and the errors a request gets stay what they were when the call was made
 * under the lock.
 */
final class Prefetched<T> {

    private final T value;
    private final RuntimeException error;
    private final boolean notAsked;

    private Prefetched(T value, RuntimeException error, boolean notAsked) {
        this.value = value;
        this.error = error;
        this.notAsked = notAsked;
    }

    /** Asks now; an exception is kept for {@link #get()}. */
    static <T> Prefetched<T> ask(Supplier<T> call) {
        try {
            return new Prefetched<>(call.get(), null, false);
        } catch (RuntimeException e) {
            return new Prefetched<>(null, e, false);
        }
    }

    /**
     * Not asked: the caller decided before the lock that the value is not needed. Reading it anyway is a programming
     * error and fails fast with {@link IllegalStateException}: the call is never made under the company lock (plan
     * decision 3), so widening what a path reads means widening what it asks before the lock.
     */
    static <T> Prefetched<T> notAsked() {
        return new Prefetched<>(null, null, true);
    }

    /** The answer, or the failure of the call. */
    T get() {
        if (notAsked) {
            throw new IllegalStateException("A value that was not asked before the company lock is needed after all");
        }
        if (error != null) {
            throw error;
        }
        return value;
    }
}
