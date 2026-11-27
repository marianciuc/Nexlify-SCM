package com.marianciuc.nexifly.notification.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.notification.domain.NotificationEn;
import com.marianciuc.nexifly.notification.domain.NotificationRepository;
import com.marianciuc.nexifly.notification.domain.RecipientEn;
import com.marianciuc.nexifly.notification.domain.RecipientRepository;
import com.marianciuc.nexifly.notification.routing.NotificationIntent;
import com.marianciuc.nexifly.notification.routing.NotificationRouter;
import com.marianciuc.nexifly.notification.service.LivePusher;
import com.marianciuc.nexifly.notification.service.RecipientService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import tools.jackson.databind.json.JsonMapper;

/** ADR-017 fan-out: a pod pushes the row stored by the shared group to the users connected to <b>this</b> pod. */
class LiveFanoutConsumerTest {

    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final UUID EVENT = UUID.fromString("7d0c8f0e-4a55-4b8a-9a0e-2b8d6f6f0001");

    NotificationRouter router = mock(NotificationRouter.class);
    RecipientRepository recipientRepo = mock(RecipientRepository.class);
    NotificationRepository notifications = mock(NotificationRepository.class);
    SimpUserRegistry registry = mock(SimpUserRegistry.class);
    LivePusher pusher = mock(LivePusher.class);
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    LiveFanoutConsumer consumer;

    RecipientEn onThisPod = recipient();
    RecipientEn elsewhere = recipient();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        Clock clock = Clock.systemUTC();
        ObjectProvider<MeterRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(meters);
        consumer = new LiveFanoutConsumer(new EnvelopeParser(JsonMapper.builder().build()), router,
                new RecipientService(mock(JdbcTemplate.class), recipientRepo, clock), notifications, registry, pusher,
                clock, provider, Duration.ofSeconds(2));
        when(recipientRepo.findByCompanyIdAndActiveTrue(COMPANY)).thenReturn(List.of(onThisPod, elsewhere));
        when(router.route(any())).thenReturn(List.of(new NotificationIntent(COMPANY, Set.of(), "ORDER", "orders",
                "Zamówienie ZAM/2026/11/1001", "msg", "ZAM/2026/11/1001", "/orders/1", "orders", "order", false)));
    }

    @Test
    void pushesTheStoredRowOnlyToSessionsOfThisPodOnceItIsCommitted() {
        connected(onThisPod.getUserId());
        NotificationEn row = row(onThisPod.getUserId());
        // the shared consumer (maybe on another pod) has not committed yet on the first poll
        when(notifications.findBySourceEventIdAndRecipientUserIdIn(eq(EVENT), anyCollection()))
                .thenReturn(List.of()).thenReturn(List.of(row));

        consumer.onDomainEvent(record());

        verify(pusher, times(1)).push(eq(onThisPod.getUserId()), any());
        verify(pusher, never()).push(eq(elsewhere.getUserId()), any());
        assertThat(meters.get("notification.fanout.lag").timer().count()).isEqualTo(1);
        assertThat(meters.get("notification.ws.sessions").gauge().value()).isEqualTo(1);
    }

    @Test
    void podWithoutSessionsDoesNothing() {
        when(registry.getUsers()).thenReturn(Set.of());
        consumer.onDomainEvent(record());
        verifyNoInteractions(notifications, pusher);
    }

    private void connected(UUID userId) {
        SimpUser user = mock(SimpUser.class);
        when(user.getName()).thenReturn(userId.toString());
        when(user.getSessions()).thenReturn(Set.of(mock(org.springframework.messaging.simp.user.SimpSession.class)));
        when(registry.getUsers()).thenReturn(Set.of(user));
    }

    private static ConsumerRecord<String, String> record() {
        return new ConsumerRecord<>("order-events", 0, 1L, "k", """
                {"eventId":"%s","eventType":"OrderSubmitted","tenantId":"%s","payload":{"orderNumber":"ZAM/2026/11/1001"}}
                """.formatted(EVENT, COMPANY));
    }

    private static NotificationEn row(UUID userId) {
        NotificationEn n = new NotificationEn();
        n.setId(UUID.randomUUID());
        n.setRecipientUserId(userId);
        n.setRecipientCompanyId(COMPANY);
        n.setType("ORDER");
        n.setCategory("orders");
        n.setTitle("Zamówienie");
        n.setMessage("msg");
        n.setSourceEventId(EVENT);
        n.setCreatedAt(Instant.now());
        return n;
    }

    private static RecipientEn recipient() {
        RecipientEn r = new RecipientEn();
        r.setUserId(UUID.randomUUID());
        r.setCompanyId(COMPANY);
        r.setRoles("PURCHASER");
        r.setEmail("x@example.com");
        return r;
    }
}
