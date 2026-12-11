package com.marianciuc.nexifly.logistic.planning;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** One partner solve at a time across all partners (WS-6 §5.14, §14.4). */
class PartnerSolverGateTest {

    private static PartnerSolverGate gate(int permits) {
        return new PartnerSolverGate(new LogisticsProperties(null, null, null, null, null, null,
                new LogisticsProperties.Partner(10, 80, null, permits, null)));
    }

    private static void awaitTrue(java.util.function.BooleanSupplier c) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (!c.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        assertThat(c.getAsBoolean()).isTrue();
    }

    @Test
    @DisplayName("secondPartnerWaitsQueued")
    void secondPartnerWaitsQueued() throws Exception {
        PartnerSolverGate gate = gate(1);
        CountDownLatch firstSolving = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicBoolean secondSolving = new AtomicBoolean();

        CompletableFuture<String> first = CompletableFuture.supplyAsync(() -> gate.run(() -> {
            firstSolving.countDown();
            await(releaseFirst);
            return "first";
        }));
        assertThat(firstSolving.await(5, TimeUnit.SECONDS)).isTrue();

        Thread secondThread = new Thread(() -> gate.run(() -> {
            secondSolving.set(true);
            return "second";
        }), "second-partner");
        secondThread.start();
        awaitTrue(() -> secondThread.getState() == Thread.State.WAITING);
        // still waiting (QUEUED) while the first one solves
        assertThat(secondSolving).isFalse();
        assertThat(gate.availablePermits()).isZero();

        releaseFirst.countDown();
        secondThread.join(5000);
        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("first");
        assertThat(secondSolving).isTrue();
        assertThat(gate.availablePermits()).isEqualTo(1);
    }

    @Test
    @DisplayName("permitIsReleasedWhenTheSolveFails")
    void permitIsReleasedWhenTheSolveFails() {
        PartnerSolverGate gate = gate(1);

        assertThatThrownBy(() -> gate.run(() -> {
            throw new IllegalStateException("solver blew up");
        })).hasMessage("solver blew up");

        assertThat(gate.availablePermits()).isEqualTo(1);
        assertThat(gate.run(() -> "next")).isEqualTo("next");
    }

    @Test
    @DisplayName("permitsFollowTheConfiguration")
    void permitsFollowTheConfiguration() {
        assertThat(gate(3).availablePermits()).isEqualTo(3);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
