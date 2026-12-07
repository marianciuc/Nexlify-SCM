package com.marianciuc.nexifly.integration.events;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookService;

import tools.jackson.databind.json.JsonMapper;

/**
 * WS-3 direct invoice events map to no public webhook event: the real handler (inside the real listener, with the
 * dedupe row run through) delivers to no webhook, subscribed or not, and does not throw.
 */
class DirectInvoiceEventsIgnoredTest {

    final WebhookService webhooks = mock(WebhookService.class);
    final WebhookRepository webhookRepository = mock(WebhookRepository.class);
    final ConnectionRepository connections = mock(ConnectionRepository.class);
    final OrderPartyRepository parties = mock(OrderPartyRepository.class);
    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final JsonMapper json = JsonMapper.builder().build();
    final DomainEventListener listener = new DomainEventListener(idempotent,
            new DomainEventHandler(webhooks, webhookRepository, connections, parties, json, Clock.systemUTC()), json);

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

    @Test
    void directInvoiceEventsDeliverToNoWebhook() {
        when(idempotent.runOnce(any(), any(), any())).thenAnswer(i -> {
            ((Runnable) i.getArgument(2)).run();
            return true;
        });
        for (String[] e : EVENTS) {
            assertThatCode(() -> listener.onEvent(envelope(e[0], e[1], e[2]))).as(e[0]).doesNotThrowAnyException();
        }
        verifyNoInteractions(webhooks, webhookRepository, connections, parties);
    }
}
