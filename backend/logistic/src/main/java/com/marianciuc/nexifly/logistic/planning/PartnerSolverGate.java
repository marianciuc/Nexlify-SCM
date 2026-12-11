package com.marianciuc.nexifly.logistic.planning;

import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import org.springframework.stereotype.Component;

/**
 * At most {@code logistics.partner.solver-permits} partner solves at a time across all partners (WS-6 §5.14): the
 * build host has no spare load for more. Fair, so partner runs go in the order they arrived. Platform runs never pass
 * through it. The caller holds no transaction while it waits here.
 */
@Component
public class PartnerSolverGate {

    private final Semaphore permits;

    public PartnerSolverGate(LogisticsProperties props) {
        this.permits = new Semaphore(props.partner().solverPermits(), true);
    }

    /** Waits for a permit, runs {@code solve}, always gives the permit back. */
    public <T> T run(Supplier<T> solve) {
        try {
            permits.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the solver", e);
        }
        try {
            return solve.get();
        } finally {
            permits.release();
        }
    }

    int availablePermits() {
        return permits.availablePermits();
    }
}
