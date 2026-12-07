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
 * WS-3 direct invoice events produce no notification: the router yields no intent, so the domain consumer neither
 * dispatches nor claims the event, and the live fan-out neither throws nor pushes (not even to a connected user).
 */
class DirectInvoiceEventsIgnoredTest {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final NotificationRouter ROUTER = new NotificationRouter(new NotificationProperties(null, null, true, null,
            PLATFORM));

    static final String ISSUED = """
            {"invoiceId":"11111111-1111-1111-1111-111111111111","invoiceNumber":"FV/2026/12/00001","kind":"DIRECT","faKind":"VAT",
             "companyId":"33333333-3333-3333-3333-333333333333","salesOrderId":"44444444-4444-4444-4444-444444444444",
             "salesOrderNumber":"ZS/2026/12/0001","counterpartyId":"22222222-2222-2222-2222-222222222222",
             "issuedAt":"2026-12-07T10:00:00Z","gross":{"amount":"123.00","currency":"PLN"},"coveredByAdvances":false,
             "lines":[{"orderLineId":"55555555-5555-5555-5555-555555555555","baseQuantity":6}]}""";
    static final String CANCELLED = """
            {"invoiceId":"11111111-1111-1111-1111-111111111111","invoiceNumber":"FV/2026/12/00001","kind":"DIRECT",
             "companyId":"33333333-3333-3333-3333-333333333333","salesOrderId":"44444444-4444-4444-4444-444444444444",
             "salesOrderNumber":"ZS/2026/12/0001","counterpartyId":"22222222-2222-2222-2222-222222222222",
             "cancelledAt":"2026-12-07T10:00:00Z","gross":{"amount":"123.00","currency":"PLN"},"coveredByAdvances":false,
             "lines":[{"orderLineId":"55555555-5555-5555-5555-555555555555","baseQuantity":-6}]}""";
    static final String KSEF = """
            {"invoiceId":"11111111-1111-1111-1111-111111111111","invoiceNumber":"FV/2026/12/00001",
             "companyId":"33333333-3333-3333-3333-333333333333","salesOrderId":"44444444-4444-4444-4444-444444444444",
             "ksefStatus":"ACCEPTED","ksefNumber":"1234567890-20261207-ABCDEF123456-AB","errorCode":null}""";

    /** The three WS-3 events as {type, aggregateType, payload}. */
    static final String[][] EVENTS = {
            {"DirectInvoiceIssued", "SalesOrder", ISSUED},
            {"DirectInvoiceCancelled", "SalesOrder", CANCELLED},
            {"InvoiceKsefStatusChanged", "Invoice", KSEF}};

    static String envelope(String type, String aggregate, String payload) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z",
                 "producer":"billing-service","aggregateType":"%s","aggregateId":"%s",
                 "tenantId":"33333333-3333-3333-3333-333333333333","payload":%s}""".formatted(UUID.randomUUID(), type,
                aggregate, UUID.randomUUID(), payload);
    }

    private static ConsumerRecord<String, String> record(String[] e) {
        return new ConsumerRecord<>("billing-events", 0, 7L, "k", envelope(e[0], e[1], e[2]));
    }

    @Test
    void domainConsumerDispatchesNothing() {
        NotificationDispatcher dispatcher = mock(NotificationDispatcher.class);
        RecipientService recipients = mock(RecipientService.class);
        ShipmentPartiesService shipments = mock(ShipmentPartiesService.class);
        IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
        DomainEventsConsumer consumer = new DomainEventsConsumer(new EnvelopeParser(JsonMapper.builder().build()),
                ROUTER, dispatcher, recipients, idempotent, shipments);

        for (String[] e : EVENTS) {
            assertThatCode(() -> consumer.onDomainEvent(record(e))).as(e[0]).doesNotThrowAnyException();
        }
        verifyNoInteractions(dispatcher, idempotent, recipients, shipments);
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

        for (String[] e : EVENTS) {
            assertThatCode(() -> consumer.onDomainEvent(record(e))).as(e[0]).doesNotThrowAnyException();
        }
        verifyNoInteractions(notifications, pusher, recipients);
    }
}
