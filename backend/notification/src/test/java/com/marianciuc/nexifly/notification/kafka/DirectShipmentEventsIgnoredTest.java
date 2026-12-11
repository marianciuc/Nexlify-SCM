package com.marianciuc.nexifly.notification.kafka;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.notification.config.NotificationProperties;
import com.marianciuc.nexifly.notification.domain.NotificationRepository;
import com.marianciuc.nexifly.notification.routing.NotificationRouter;
import com.marianciuc.nexifly.notification.service.LivePusher;
import com.marianciuc.nexifly.notification.service.NotificationDispatcher;
import com.marianciuc.nexifly.notification.service.RecipientService;
import com.marianciuc.nexifly.notification.service.ShipmentPartiesService;
import io.micrometer.core.instrument.MeterRegistry;

import tools.jackson.databind.json.JsonMapper;

/**
 * WS-6 direct-sale shipments of a partner fleet produce no notification: the router yields no intent, so the domain
 * consumer neither dispatches nor claims the event, and the live fan-out neither throws nor pushes.
 */
class DirectShipmentEventsIgnoredTest {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID PARTNER = UUID.fromString("00000000-0000-0000-0000-000000000030");
    static final NotificationRouter ROUTER = new NotificationRouter(new NotificationProperties(null, null, true, null,
            PLATFORM));

    static final String PAYLOAD = """
            {"orderId":null,"shipmentId":"11111111-1111-1111-1111-111111111111","shipmentNumber":"DW/2026/12/0001",
             "kind":"DIRECT","carrierCompanyId":"00000000-0000-0000-0000-000000000030","carrierKind":"PARTNER",
             "salesOrderId":"44444444-4444-4444-4444-444444444444","salesOrderNumber":"ZS/2026/12/0001",
             "buyerCompanyId":"22222222-2222-2222-2222-222222222222",
             "sellerCompanyId":"00000000-0000-0000-0000-000000000030","inFull":true,"stage":"DELIVERY",
             "willRetry":true,"risk":"HIGH","deliveryEta":"2026-12-07T10:00:00Z"}""";

    static final String[] TYPES = {"ShipmentPlanned", "ShipmentPickedUp", "ShipmentDelivered", "ShipmentDeliveryFailed",
            "ShipmentCancelled", "SealMismatchDetected", "DeliveryRiskChanged"};

    static String envelope(String type) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z",
                 "producer":"logistic-service","aggregateType":"Shipment","aggregateId":"%s",
                 "tenantId":"%s","payload":%s}""".formatted(UUID.randomUUID(), type, UUID.randomUUID(), PARTNER, PAYLOAD);
    }

    private static ConsumerRecord<String, String> record(String type) {
        return new ConsumerRecord<>("logistics-events", 0, 7L, "k", envelope(type));
    }

    @Test
    void directShipmentEventsIgnored() {
        NotificationDispatcher dispatcher = mock(NotificationDispatcher.class);
        RecipientService recipients = mock(RecipientService.class);
        ShipmentPartiesService shipments = mock(ShipmentPartiesService.class);
        IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
        DomainEventsConsumer consumer = new DomainEventsConsumer(new EnvelopeParser(JsonMapper.builder().build()),
                ROUTER, dispatcher, recipients, idempotent, shipments);

        for (String type : TYPES) {
            assertThatCode(() -> consumer.onDomainEvent(record(type))).as(type).doesNotThrowAnyException();
        }
        verifyNoInteractions(dispatcher, idempotent, recipients);
    }

    @Test
    void directShipmentIsNotRecordedAsTripParty() {
        org.springframework.jdbc.core.JdbcTemplate jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        ShipmentPartiesService parties = new ShipmentPartiesService(jdbc, Clock.systemUTC());
        var event = new com.marianciuc.nexifly.notification.routing.DomainEvent(UUID.randomUUID(), "logistics-events",
                "ShipmentPlanned", PARTNER, JsonMapper.builder().build().readTree(
                PAYLOAD.replace("\"orderId\":null", "\"orderId\":null,\"tripId\":\"" + UUID.randomUUID() + "\"")));
        parties.record(event);
        verifyNoInteractions(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void liveFanoutNeitherThrowsNorPushes() {
        NotificationRepository notifications = mock(NotificationRepository.class);
        SimpUserRegistry registry = mock(SimpUserRegistry.class);
        LivePusher pusher = mock(LivePusher.class);
        RecipientService recipients = mock(RecipientService.class);
        ObjectProvider<MeterRegistry> meters = mock(ObjectProvider.class);
        SimpUser user = mock(SimpUser.class);
        when(user.getName()).thenReturn(UUID.randomUUID().toString());
        when(user.getSessions()).thenReturn(Set.of(mock(SimpSession.class)));
        when(registry.getUsers()).thenReturn(Set.of(user));
        LiveFanoutConsumer consumer = new LiveFanoutConsumer(new EnvelopeParser(JsonMapper.builder().build()), ROUTER,
                recipients, notifications, registry, pusher, Clock.systemUTC(), meters, Duration.ofMillis(10));

        for (String type : TYPES) {
            assertThatCode(() -> consumer.onDomainEvent(record(type))).as(type).doesNotThrowAnyException();
        }
        verifyNoInteractions(notifications, pusher, recipients);
    }
}
