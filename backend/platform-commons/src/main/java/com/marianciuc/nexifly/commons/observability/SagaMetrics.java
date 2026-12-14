package com.marianciuc.nexifly.commons.observability;

import java.time.Duration;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * Saga metrics of note 20 §3 / note 08 §11 for the orchestrator (orders): {@code saga_timeouts_total{step}} (alert
 * A6), {@code saga_compensations_total{reason}} and {@code saga_step_duration_seconds{step}} (histogram). Tag values
 * are enum names (step, reason code) — never an order id. Auto-configured as a bean when a {@link MeterRegistry}
 * exists.
 */
public class SagaMetrics {

    private final MeterRegistry registry;

    public SagaMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void timeout(String step) {
        Counter.builder("saga.timeouts").description("Saga steps whose deadline passed")
                .tag("step", step).register(registry).increment();
    }

    public void compensation(String reason) {
        Counter.builder("saga.compensations").description("Saga compensations by reason code")
                .tag("reason", reason).register(registry).increment();
    }

    public void stepCompleted(String step, Duration took) {
        Timer.builder("saga.step.duration").description("Time a saga spent in a step").publishPercentileHistogram()
                .tag("step", step).register(registry).record(took);
    }
}
