package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Counter;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import com.marianciuc.nexifly.rfq.store.RfqStore;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Time-driven transitions (note 23 §3): PUBLISHED → CLOSED at the deadline (RfqDeadlineJob) and an unanswered
 * counter-offer → EXPIRED after its window (NEGOTIATING → CLOSED, bid unchanged). Each tender is handled in its own
 * transaction under {@code FOR UPDATE}, so the job is idempotent and safe with several instances.
 */
@Slf4j
@Component
public class RfqLifecycleJob {

    private final RfqStore store;
    private final RfqEvents events;
    private final TransactionTemplate tx;
    private final Clock clock;

    public RfqLifecycleJob(RfqStore store, RfqEvents events, TransactionTemplate tx, Clock clock) {
        this.store = store;
        this.events = events;
        this.tx = tx;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${nexlify.rfq.lifecycle-job-delay-ms:60000}", initialDelay = 5000)
    @SchedulerLock(name = "rfq-lifecycle", lockAtMostFor = "PT5M", lockAtLeastFor = "PT10S")
    public void run() {
        Instant now = clock.instant();
        for (UUID id : store.publishedPastDeadline(now)) {
            try {
                tx.executeWithoutResult(s -> closeAtDeadline(id, now));
            } catch (RuntimeException e) {
                log.warn("Closing tender {} failed: {}", id, e.getMessage());
            }
        }
        for (UUID id : store.openCountersPastDue(now)) {
            try {
                tx.executeWithoutResult(s -> expireCounter(id, now));
            } catch (RuntimeException e) {
                log.warn("Expiring counter-offer {} failed: {}", id, e.getMessage());
            }
        }
    }

    void closeAtDeadline(UUID rfqId, Instant now) {
        store.findRfqForUpdate(rfqId).filter(r -> Rfq.PUBLISHED.equals(r.getStatus()) && !r.getDeadline().isAfter(now))
                .ifPresent(rfq -> {
                    rfq.setStatus(Rfq.CLOSED);
                    rfq.setClosedAt(now);
                    rfq.setUpdatedAt(now);
                    store.updateRfq(rfq);
                    events.closed(rfq, "DEADLINE");
                });
    }

    void expireCounter(UUID counterId, Instant now) {
        Counter peek = store.findCounter(counterId).orElse(null);
        if (peek == null) {
            return;
        }
        Rfq rfq = store.findRfqForUpdate(peek.getRfqId()).orElse(null);
        Counter c = store.findCounterForUpdate(counterId).orElse(null);
        if (rfq == null || c == null || !Counter.OPEN.equals(c.getStatus()) || c.getDueAt().isAfter(now)) {
            return;
        }
        c.setStatus(Counter.EXPIRED);
        store.saveCounter(c);
        store.findBid(c.getBidId()).filter(b -> Bid.COUNTERED.equals(b.getStatus())).ifPresent(b -> {
            b.setStatus(rfq.getShortlist().contains(b.getSellerCompanyId().toString()) ? Bid.SHORTLISTED : Bid.SUBMITTED);
            b.setCounterId(null);
            b.setUpdatedAt(now);
            store.saveBid(b);
        });
        if (Rfq.NEGOTIATING.equals(rfq.getStatus())) {
            rfq.setStatus(Rfq.CLOSED);
            rfq.setUpdatedAt(now);
            store.updateRfq(rfq);
        }
        events.counterAnswered(rfq, c, "EXPIRED", null);
    }
}
