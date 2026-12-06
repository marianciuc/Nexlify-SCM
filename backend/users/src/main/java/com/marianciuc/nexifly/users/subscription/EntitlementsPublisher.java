package com.marianciuc.nexifly.users.subscription;

import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.users.support.UserEvents;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends CompanyEntitlementsChanged for subscriptions whose {@code published_version < version} — the first
 * publication for companies migrated by V13 / seeded, and a safety net for rows changed without the service.
 * {@link SubscriptionService} writes publish immediately. {@code nexlify.plans.publisher-enabled=false} turns the
 * schedule off (tests call {@link #publishPending()} directly).
 */
@Component
public class EntitlementsPublisher {

    private static final Logger log = LoggerFactory.getLogger(EntitlementsPublisher.class);

    private final CompanySubscriptionRepository subscriptions;
    private final SubscriptionService service;
    private final UserEvents events;
    private final TransactionTemplate tx;
    private final boolean enabled;

    public EntitlementsPublisher(CompanySubscriptionRepository subscriptions, SubscriptionService service,
                                 UserEvents events, TransactionTemplate tx,
                                 @Value("${nexlify.plans.publisher-enabled:true}") boolean enabled) {
        this.subscriptions = subscriptions;
        this.service = service;
        this.events = events;
        this.tx = tx;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "PT30S")
    @SchedulerLock(name = "users-entitlements-publish", lockAtMostFor = "PT5M", lockAtLeastFor = "PT5S")
    public void scheduled() {
        if (!enabled) {
            return;
        }
        MDC.put(CorrelationId.MDC_KEY, UUID.randomUUID().toString());
        try {
            publishPending();
        } finally {
            MDC.remove(CorrelationId.MDC_KEY);
        }
    }

    /**
     * One short transaction per unpublished row: event, then {@code published_version = version}. A row that fails
     * (e.g. a plan missing from the catalogue) is logged and skipped, so it cannot block the other companies; it is
     * retried on the next run.
     */
    public void publishPending() {
        java.util.List<CompanySubscription> pending = subscriptions.findUnpublished();
        int sent = 0;
        int failed = 0;
        for (CompanySubscription s : pending) {
            try {
                Integer n = tx.execute(status -> {
                    events.entitlementsChanged(s.getCompanyId(), s.getVersion(), service.entitlements(s));
                    return subscriptions.markPublished(s.getCompanyId(), s.getVersion());
                });
                sent += n == null ? 0 : n;
            } catch (RuntimeException e) {
                failed++;
                log.error("CompanyEntitlementsChanged for company {} (version {}) not published, skipped: {}",
                        s.getCompanyId(), s.getVersion(), e.getMessage(), e);
            }
        }
        if (sent > 0 || failed > 0) {
            log.info("Published CompanyEntitlementsChanged for {} companies, {} failed", sent, failed);
        }
    }
}
