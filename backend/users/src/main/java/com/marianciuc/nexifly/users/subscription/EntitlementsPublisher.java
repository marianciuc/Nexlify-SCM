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

    /** One transaction: event per unpublished row, then {@code published_version = version}. */
    public void publishPending() {
        Integer sent = tx.execute(status -> {
            int n = 0;
            for (CompanySubscription s : subscriptions.findUnpublished()) {
                events.entitlementsChanged(s.getCompanyId(), s.getVersion(), service.entitlements(s));
                n += subscriptions.markPublished(s.getCompanyId(), s.getVersion());
            }
            return n;
        });
        if (sent != null && sent > 0) {
            log.info("Published CompanyEntitlementsChanged for {} companies", sent);
        }
    }
}
