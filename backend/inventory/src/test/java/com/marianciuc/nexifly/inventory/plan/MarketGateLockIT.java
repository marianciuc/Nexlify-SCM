package com.marianciuc.nexifly.inventory.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The MARKET gate and the MARKET-off event serialise on the company's entitlement row: an activation that passed
 * the gate commits before the event's pause runs, so the pause sees (and pauses) the freshly activated offer.
 */
class MarketGateLockIT extends IntegrationTestBase {

    @Autowired
    EntitlementsProjection projection;
    @Autowired
    EntitlementsListener listener;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager txManager;

    @Test
    void activationThatPassedTheGate_isPausedByAConcurrentMarketOffEvent() throws Exception {
        UUID seller = UUID.randomUUID();
        listener.onMessage(PlanEvents.magazyn(seller, 1, List.of("MARKET")));
        UUID offer = PlanTestOffers.offer(jdbc, PlanTestOffers.master(jdbc), seller, "PAUSED");

        CountDownLatch gatePassed = new CountDownLatch(1);
        CountDownLatch activate = new CountDownLatch(1);
        CompletableFuture<Void> activation = CompletableFuture.runAsync(() ->
                new TransactionTemplate(txManager).executeWithoutResult(status -> {
                    projection.requireMarket(seller);
                    gatePassed.countDown();
                    await(activate);
                    jdbc.update("UPDATE offers SET status = 'ACTIVE' WHERE id = ?", offer);
                }));
        assertThat(gatePassed.await(10, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Void> marketOff = CompletableFuture.runAsync(() ->
                listener.onMessage(PlanEvents.magazyn(seller, 2, List.of())));
        boolean blocked = waitForLockWait();
        assertThat(marketOff).isNotDone();
        activate.countDown();
        activation.get(10, TimeUnit.SECONDS);
        marketOff.get(10, TimeUnit.SECONDS);

        assertThat(blocked).as("the event waits for the gate's row lock").isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM offers WHERE id = ?", String.class, offer))
                .isEqualTo("PAUSED");
    }

    @Test
    void gate_requiresTheCallersTransaction() {
        assertThatThrownBy(() -> projection.requireMarket(UUID.randomUUID()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> projection.hasMarket(UUID.randomUUID()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    /** true once some backend waits on a lock while touching company_entitlements (max 5 s). */
    private boolean waitForLockWait() throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            Long waiting = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM pg_stat_activity
                    WHERE wait_event_type = 'Lock' AND query ILIKE '%company_entitlements%'
                    """, Long.class);
            if (waiting != null && waiting > 0) {
                return true;
            }
            Thread.sleep(100);
        }
        return false;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
