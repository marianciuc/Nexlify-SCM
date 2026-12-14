package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Counter;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import com.marianciuc.nexifly.rfq.store.RfqStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.marianciuc.nexifly.rfq.service.RfqFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-RFQ-01 deadline job (PUBLISHED → CLOSED) and T-RFQ-08 counter expiry (48 h of silence → EXPIRED, tender back
 * to CLOSED, bid unchanged) — note 23 §3.
 */
class RfqLifecycleJobTest {

    RfqStore store = mock(RfqStore.class);
    RfqEvents events = mock(RfqEvents.class);
    PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    RfqLifecycleJob job;
    Rfq rfq;

    @BeforeEach
    void setUp() {
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        job = new RfqLifecycleJob(store, events, new TransactionTemplate(txManager), Clock.fixed(NOW, ZoneOffset.UTC));
        rfq = closedRfq(true);
        rfq.setStatus(Rfq.PUBLISHED);
        rfq.setDeadline(NOW);
        when(store.findRfqForUpdate(rfq.getId())).thenReturn(Optional.of(rfq));
    }

    Counter counter(Bid bid, String status, Duration dueIn) {
        Counter c = new Counter();
        c.setId(UUID.randomUUID());
        c.setRfqId(rfq.getId());
        c.setBidId(bid.getId());
        c.setSellerCompanyId(bid.getSellerCompanyId());
        c.setStatus(status);
        c.setDueAt(NOW.plus(dueIn));
        when(store.findCounter(c.getId())).thenReturn(Optional.of(c));
        when(store.findCounterForUpdate(c.getId())).thenReturn(Optional.of(c));
        when(store.findBid(bid.getId())).thenReturn(Optional.of(bid));
        return c;
    }

    @Test
    void deadlineClosesThePublishedTenderOnce() {
        when(store.publishedPastDeadline(NOW)).thenReturn(List.of(rfq.getId()));

        job.run();

        assertThat(rfq.getStatus()).isEqualTo(Rfq.CLOSED);
        assertThat(rfq.getClosedAt()).isEqualTo(NOW);
        verify(store).updateRfq(rfq);
        verify(events).closed(rfq, "DEADLINE");
    }

    @Test
    void deadlineIgnoresTendersAlreadyMovedOnOrNotYetDue() {
        rfq.setStatus(Rfq.CANCELLED);
        job.closeAtDeadline(rfq.getId(), NOW);
        rfq.setStatus(Rfq.PUBLISHED);
        rfq.setDeadline(NOW.plusSeconds(1));
        job.closeAtDeadline(rfq.getId(), NOW);
        job.closeAtDeadline(UUID.randomUUID(), NOW);

        assertThat(rfq.getStatus()).isEqualTo(Rfq.PUBLISHED);
        verify(events, never()).closed(any(), anyString());
    }

    @Test
    void oneFailingTenderDoesNotStopTheOthers() {
        UUID broken = UUID.randomUUID();
        when(store.findRfqForUpdate(broken)).thenThrow(new IllegalStateException("row lock timeout"));
        when(store.publishedPastDeadline(NOW)).thenReturn(List.of(broken, rfq.getId()));
        UUID brokenCounter = UUID.randomUUID();
        when(store.findCounter(brokenCounter)).thenThrow(new IllegalStateException("db down"));
        when(store.openCountersPastDue(NOW)).thenReturn(List.of(brokenCounter));

        job.run();

        assertThat(rfq.getStatus()).isEqualTo(Rfq.CLOSED);
    }

    @Test
    void T_RFQ_08_silentCounterExpiresAndTheTenderIsClosedAgain() {
        rfq.setStatus(Rfq.NEGOTIATING);
        rfq.getShortlist().add(A.toString());
        Bid bidA = bid(rfq, A, Bid.COUNTERED, "L1", "17.20", 400);
        Counter c = counter(bidA, Counter.OPEN, Duration.ZERO);
        bidA.setCounterId(c.getId());
        when(store.openCountersPastDue(NOW)).thenReturn(List.of(c.getId()));

        job.run();

        assertThat(c.getStatus()).isEqualTo(Counter.EXPIRED);
        assertThat(bidA.getStatus()).isEqualTo(Bid.SHORTLISTED);
        assertThat(bidA.getCounterId()).isNull();
        assertThat(bidA.getLines().getFirst().getUnitPrice()).isEqualTo("17.20");
        assertThat(rfq.getStatus()).isEqualTo(Rfq.CLOSED);
        verify(events).counterAnswered(rfq, c, "EXPIRED", null);
    }

    @Test
    void expiredCounterOfANotShortlistedBidReturnsItToSubmittedAndKeepsAnAwardedTender() {
        rfq.setStatus(Rfq.AWARDED);
        Bid bidB = bid(rfq, B, Bid.ACCEPTED, "L1", "17.20", 400);
        Counter c = counter(bidB, Counter.OPEN, Duration.ofSeconds(-5));

        job.expireCounter(c.getId(), NOW);

        assertThat(c.getStatus()).isEqualTo(Counter.EXPIRED);
        assertThat(bidB.getStatus()).isEqualTo(Bid.ACCEPTED); // only a COUNTERED bid is reverted
        assertThat(rfq.getStatus()).isEqualTo(Rfq.AWARDED);
        verify(store, never()).updateRfq(any());

        Bid countered = bid(rfq, B, Bid.COUNTERED, "L1", "17.20", 400);
        Counter c2 = counter(countered, Counter.OPEN, Duration.ofSeconds(-5));
        job.expireCounter(c2.getId(), NOW);
        assertThat(countered.getStatus()).isEqualTo(Bid.SUBMITTED);
    }

    @Test
    void answeredNotYetDueOrVanishedCountersAreLeftAlone() {
        Bid bidA = bid(rfq, A, Bid.COUNTERED, "L1", "17.20", 400);
        Counter answered = counter(bidA, Counter.ANSWERED, Duration.ofHours(-1));
        Counter notDue = counter(bidA, Counter.OPEN, Duration.ofHours(1));

        job.expireCounter(answered.getId(), NOW);
        job.expireCounter(notDue.getId(), NOW);
        job.expireCounter(UUID.randomUUID(), NOW);
        Counter orphan = counter(bidA, Counter.OPEN, Duration.ofHours(-1));
        orphan.setRfqId(UUID.randomUUID());
        job.expireCounter(orphan.getId(), NOW);
        Counter lost = counter(bidA, Counter.OPEN, Duration.ofHours(-1));
        when(store.findCounterForUpdate(lost.getId())).thenReturn(Optional.empty());
        job.expireCounter(lost.getId(), NOW);

        assertThat(answered.getStatus()).isEqualTo(Counter.ANSWERED);
        assertThat(notDue.getStatus()).isEqualTo(Counter.OPEN);
        assertThat(orphan.getStatus()).isEqualTo(Counter.OPEN);
        assertThat(bidA.getStatus()).isEqualTo(Bid.COUNTERED);
        verify(store, never()).saveCounter(any());
        verify(events, never()).counterAnswered(any(), any(), anyString(), any());
    }
}
