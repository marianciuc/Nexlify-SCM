package com.marianciuc.nexifly.billing.direct;

import java.util.function.Supplier;

import lombok.extern.slf4j.Slf4j;

/**
 * An answer of another service (inventory's order snapshot, users' company profile) asked <b>before</b> the company
 * lock (WS-4 plan decision 3: no HTTP call while a money lock is held). A failure is kept and thrown where the value is
 * first needed, so the order of the checks and the errors a request gets stay what they were when the call was made
 * under the lock.
 */
@Slf4j
final class Prefetched<T> {

    private final T value;
    private final RuntimeException error;
    private final Supplier<T> late;

    private Prefetched(T value, RuntimeException error, Supplier<T> late) {
        this.value = value;
        this.error = error;
        this.late = late;
    }

    /** Asks now; an exception is kept for {@link #get()}. */
    static <T> Prefetched<T> ask(Supplier<T> call) {
        try {
            return new Prefetched<>(call.get(), null, null);
        } catch (RuntimeException e) {
            return new Prefetched<>(null, e, null);
        }
    }

    /**
     * Not asked: the caller decided before the lock that the value is not needed. Should it be needed after all, it is
     * asked then (under the lock, logged) rather than failing the request.
     */
    static <T> Prefetched<T> notAsked(Supplier<T> call) {
        return new Prefetched<>(null, null, call);
    }

    /** The answer, or the failure of the call. */
    T get() {
        if (late != null) {
            log.warn("A value not asked before the company lock is asked under it");
            return late.get();
        }
        if (error != null) {
            throw error;
        }
        return value;
    }
}
