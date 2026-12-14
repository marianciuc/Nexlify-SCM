package com.marianciuc.nexifly.notification.kafka;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.notification.domain.NotificationEn;
import com.marianciuc.nexifly.notification.domain.NotificationRepository;
import com.marianciuc.nexifly.notification.domain.RecipientEn;
import com.marianciuc.nexifly.notification.routing.DomainEvent;
import com.marianciuc.nexifly.notification.routing.NotificationIntent;
import com.marianciuc.nexifly.notification.routing.NotificationRouter;
import com.marianciuc.nexifly.notification.service.LivePusher;
import com.marianciuc.nexifly.notification.service.RecipientService;
import com.marianciuc.nexifly.notification.web.AppNotificationDto;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

/**
 * Live fan-out between replicas (ADR-017, note 12 §4). The shared group {@code notification}
 * ({@link DomainEventsConsumer}) stores the rows and queues e-mails on exactly one pod; this listener runs in a
 * consumer group <b>of its own per pod</b> ({@code notification-ws-${POD_NAME}}, offset reset {@code latest}), so every
 * replica sees every event and pushes the stored rows to the STOMP sessions it holds itself
 * ({@link SimpUserRegistry}). No sticky sessions, no broker relay. A user with no live session anywhere gets the
 * notification from the REST history after reconnecting.
 *
 * <p>The row is written by whichever pod consumed the event in the shared group, maybe a little later than this pod
 * sees it: the listener waits up to {@code nexlify.notification.fanout.wait} for the rows of the connected
 * recipients. Metrics: {@code notification_ws_sessions}, {@code notification_fanout_lag_seconds}.
 */
@Component
@ConditionalOnProperty(name = "nexlify.notification.fanout.enabled", havingValue = "true", matchIfMissing = true)
public class LiveFanoutConsumer {

    private static final Logger log = LoggerFactory.getLogger(LiveFanoutConsumer.class);
    private static final Duration POLL = Duration.ofMillis(150);

    private final EnvelopeParser parser;
    private final NotificationRouter router;
    private final RecipientService recipients;
    private final NotificationRepository notifications;
    private final SimpUserRegistry users;
    private final LivePusher pusher;
    private final Clock clock;
    private final Duration wait;
    private final Timer lag;

    public LiveFanoutConsumer(EnvelopeParser parser, NotificationRouter router, RecipientService recipients,
                              NotificationRepository notifications, SimpUserRegistry users, LivePusher pusher,
                              Clock clock, ObjectProvider<MeterRegistry> meterRegistry,
                              @Value("${nexlify.notification.fanout.wait:PT5S}") Duration wait) {
        this.parser = parser;
        this.router = router;
        this.recipients = recipients;
        this.notifications = notifications;
        this.users = users;
        this.pusher = pusher;
        this.clock = clock;
        this.wait = wait;
        MeterRegistry registry = meterRegistry.getIfAvailable();
        if (registry != null) {
            Gauge.builder("notification.ws.sessions", users, r -> r.getUsers().stream()
                            .mapToInt(u -> u.getSessions().size()).sum())
                    .description("STOMP sessions held by this pod").register(registry);
            this.lag = Timer.builder("notification.fanout.lag")
                    .description("Shared-group store → live push on this pod").register(registry);
        } else {
            this.lag = null;
        }
    }

    @KafkaListener(id = "notification-live-fanout",
            topics = {"order-events", "billing-events", "logistics-events", "rfq-events", "user-events",
                    "integration-events", "inventory-events", "analytics-events"},
            groupId = "${nexlify.notification.fanout.group-id}",
            properties = {"auto.offset.reset=latest"})
    public void onDomainEvent(ConsumerRecord<String, String> record) {
        Set<UUID> connected = connectedUsers();
        if (connected.isEmpty()) {
            return; // nobody on this pod: nothing to push (rows stay in the history)
        }
        DomainEvent event;
        try {
            event = parser.parse(record);
        } catch (JacksonException e) {
            return; // the shared consumer logs it
        }
        Set<UUID> expected = new HashSet<>();
        for (NotificationIntent intent : router.route(event)) {
            for (RecipientEn r : recipients.resolve(intent.companyId(), intent.roles())) {
                if (connected.contains(r.getUserId())) {
                    expected.add(r.getUserId());
                }
            }
        }
        if (expected.isEmpty()) {
            return;
        }
        int pushed = pushStored(event.eventId(), expected);
        if (pushed > 0) {
            log.info("{} {} pushed live to {} local session user(s)", event.eventType(), event.eventId(), pushed);
        }
    }

    /** Waits for the shared consumer's rows (bounded) and pushes each one exactly once. */
    int pushStored(UUID eventId, Set<UUID> expected) {
        Instant deadline = clock.instant().plus(wait);
        Map<UUID, NotificationEn> rows = new HashMap<>();
        Set<UUID> pending = new HashSet<>(expected);
        int pushed = 0;
        while (true) {
            List<NotificationEn> found = notifications.findBySourceEventIdAndRecipientUserIdIn(eventId, pending);
            for (NotificationEn n : found) {
                if (rows.putIfAbsent(n.getRecipientUserId(), n) == null) {
                    pusher.push(n.getRecipientUserId(), AppNotificationDto.from(n));
                    pending.remove(n.getRecipientUserId());
                    pushed++;
                    if (lag != null && n.getCreatedAt() != null) {
                        lag.record(Duration.between(n.getCreatedAt(), clock.instant()).abs());
                    }
                }
            }
            if (pending.isEmpty() || !clock.instant().isBefore(deadline)) {
                if (!pending.isEmpty()) {
                    log.debug("Event {}: no stored row for {} connected user(s) (preferences or not routed)",
                            eventId, pending.size());
                }
                return pushed;
            }
            try {
                Thread.sleep(POLL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return pushed;
            }
        }
    }

    private Set<UUID> connectedUsers() {
        Set<UUID> out = new HashSet<>();
        for (SimpUser u : users.getUsers()) {
            try {
                out.add(UUID.fromString(u.getName()));
            } catch (IllegalArgumentException e) {
                // not a user-id principal
            }
        }
        return out;
    }
}
