package com.marianciuc.nexifly.integration.connection;

import com.marianciuc.nexifly.commons.plan.PlanFeature;
import com.marianciuc.nexifly.integration.apikey.ApiKeyEntry;
import com.marianciuc.nexifly.integration.apikey.ApiKeyRegistry;
import com.marianciuc.nexifly.integration.apikey.ApiKeysStale;
import com.marianciuc.nexifly.integration.plan.EntitlementsProjection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Keeps the gateway's view of the API keys ({@link ApiKeyRegistry}) equal to the database (WS-0b).
 * <ul>
 *   <li>Every change of a connection publishes after the commit: a revoked key vanishes from Redis at once.</li>
 *   <li>A plan change ({@link ApiKeysStale}) or a blocked company re-syncs the company's keys: without the
 *       feature {@code API} the entry stays but flags {@code featureApi=false} (gateway: 402).</li>
 *   <li>A periodic reconcile republishes all active keys and deletes entries without a live key. This bounds the
 *       staleness after a lost Redis write or a Redis flush (default 5 min); explicit revocation does not wait for it.</li>
 *   <li>The gateway's {@code lastused} markers are flushed into {@code connections.last_used_at}.</li>
 * </ul>
 */
@Component
public class ApiKeySync {

    private static final Logger log = LoggerFactory.getLogger(ApiKeySync.class);

    private final ConnectionRepository connections;
    private final ApiKeyRegistry registry;
    private final EntitlementsProjection entitlements;
    private final Clock clock;

    public ApiKeySync(ConnectionRepository connections, ApiKeyRegistry registry, EntitlementsProjection entitlements,
                      Clock clock) {
        this.connections = connections;
        this.registry = registry;
        this.entitlements = entitlements;
        this.clock = clock;
    }

    /**
     * Publishes (or removes) the Redis entries of one connection once the surrounding transaction committed.
     *
     * @param retiredHashes hashes that must stop working now (the key a rotation replaced without a grace period)
     */
    public void publishAfterCommit(ConnectionEn connection, String... retiredHashes) {
        UUID companyId = connection.getCompanyId();
        runAfterCommit(() -> {
            try {
                publish(connection, entitlements.forCompany(companyId).has(PlanFeature.API), clock.instant());
                for (String retired : retiredHashes) {
                    registry.remove(retired);
                }
            } catch (RuntimeException e) {
                log.warn("API key {} not published to Redis (reconcile will retry): {}", connection.getId(), e.toString());
            }
        });
    }

    private static void runAfterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    void publish(ConnectionEn c, boolean featureApi, Instant now) {
        if (!c.isActive()) {
            registry.remove(c.getKeyHash());
            registry.remove(c.getPreviousKeyHash());
            return;
        }
        ApiKeyEntry entry = new ApiKeyEntry(c.getId().toString(), c.getCompanyId().toString(), c.getName(),
                c.scopeList(), c.capabilityList(), c.getRateLimitPerMinute(), featureApi);
        registry.put(c.getKeyHash(), entry, null);
        if (c.previousKeyValidAt(now)) {
            registry.put(c.getPreviousKeyHash(), entry, Duration.between(now, c.getPreviousKeyExpiresAt()));
        } else {
            registry.remove(c.getPreviousKeyHash());
        }
    }

    @EventListener
    public void onStale(ApiKeysStale event) {
        syncCompany(event.companyId());
    }

    /** Re-publishes every key of the company with the current plan flag (plan change, company blocked). */
    @Transactional(readOnly = true)
    public void syncCompany(UUID companyId) {
        boolean api = entitlements.forCompany(companyId).has(PlanFeature.API);
        Instant now = clock.instant();
        try {
            connections.findByCompanyIdOrderByCreatedAtDesc(companyId).forEach(c -> publish(c, api, now));
        } catch (RuntimeException e) {
            log.warn("API keys of company {} not synced to Redis (reconcile will retry): {}", companyId, e.toString());
        }
    }

    /** Full reconcile; returns the number of published entries. */
    @Transactional(readOnly = true)
    public int reconcile() {
        Instant now = clock.instant();
        Map<UUID, Boolean> plan = new java.util.HashMap<>();
        Set<String> expected = new HashSet<>();
        List<ConnectionEn> active = connections.findByStatus(ConnectionEn.ACTIVE);
        for (ConnectionEn c : active) {
            boolean api = plan.computeIfAbsent(c.getCompanyId(), id -> entitlements.forCompany(id).has(PlanFeature.API));
            publish(c, api, now);
            expected.add(c.getKeyHash());
            if (c.previousKeyValidAt(now)) {
                expected.add(c.getPreviousKeyHash());
            }
        }
        for (String orphan : registry.publishedHashes()) {
            if (!expected.contains(orphan)) {
                registry.remove(orphan);
            }
        }
        return active.size();
    }

    /** Moves the gateway's use markers into {@code last_used_at}; returns how many connections were touched. */
    @Transactional
    public int flushLastUsed() {
        int touched = 0;
        for (Map.Entry<String, Long> e : registry.lastUsed().entrySet()) {
            try {
                touched += connections.touchLastUsed(UUID.fromString(e.getKey()), Instant.ofEpochMilli(e.getValue()));
            } catch (IllegalArgumentException bad) {
                log.warn("Ignoring last-used marker of a malformed connection id");
            }
            registry.clearLastUsed(e.getKey(), e.getValue());
        }
        return touched;
    }

    @Scheduled(fixedDelayString = "${nexlify.integration.api-keys.reconcile-interval-ms:300000}",
            initialDelayString = "${nexlify.integration.api-keys.reconcile-initial-delay-ms:5000}")
    @SchedulerLock(name = "integration-api-key-reconcile", lockAtMostFor = "PT5M", lockAtLeastFor = "PT5S")
    public void scheduledReconcile() {
        try {
            log.debug("API key reconcile published {} keys", reconcile());
        } catch (RuntimeException e) {
            log.warn("API key reconcile failed: {}", e.toString());
        }
    }

    @Scheduled(fixedDelayString = "${nexlify.integration.api-keys.last-used-flush-interval-ms:30000}",
            initialDelayString = "${nexlify.integration.api-keys.last-used-flush-initial-delay-ms:15000}")
    @SchedulerLock(name = "integration-api-key-last-used", lockAtMostFor = "PT2M", lockAtLeastFor = "PT5S")
    public void scheduledFlush() {
        try {
            flushLastUsed();
        } catch (RuntimeException e) {
            log.warn("API key last-used flush failed: {}", e.toString());
        }
    }
}
