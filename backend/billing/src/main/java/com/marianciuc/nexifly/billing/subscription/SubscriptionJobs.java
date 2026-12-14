package com.marianciuc.nexifly.billing.subscription;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Plan checkouts nobody paid within the session TTL become EXPIRED. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "billing.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class SubscriptionJobs {

    private final SubscriptionCheckoutService service;

    @Scheduled(fixedDelayString = "${billing.jobs.subscription-expiry-delay:5m}", initialDelayString = "60s")
    @SchedulerLock(name = "billing-subscription-checkout-expiry", lockAtMostFor = "PT5M")
    public void expire() {
        int n = service.expireStale();
        if (n > 0) {
            log.info("expired {} open plan checkout(s)", n);
        }
    }
}
