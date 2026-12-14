package com.marianciuc.nexifly.commons.scheduling;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@code @Scheduled} method that is deliberately <b>not</b> under ShedLock (ADR-019 (1)): a per-row worker
 * that claims its rows with {@code FOR UPDATE SKIP LOCKED} (or an equivalent lease), has no ordering requirement and
 * is therefore safe — and meant — to run on every replica. Every other {@code @Scheduled} method needs
 * {@code @SchedulerLock}; {@code ScheduledJobLockGuard} (commons test fixtures) enforces it per service.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface SkipLockedJob {

    /** Why replicas cannot double-process, e.g. {@code "email_outbox rows claimed FOR UPDATE SKIP LOCKED"}. */
    String value();
}
