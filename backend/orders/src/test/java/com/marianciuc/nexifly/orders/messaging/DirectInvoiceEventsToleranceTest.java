package com.marianciuc.nexifly.orders.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.orders.directory.ProjectionHandler;
import com.marianciuc.nexifly.orders.rfq.RfqAwardService;
import com.marianciuc.nexifly.orders.saga.BlockedCompanyOrders;
import com.marianciuc.nexifly.orders.saga.OrderSagaOrchestrator;
import com.marianciuc.nexifly.orders.support.Topics;

import tools.jackson.databind.json.JsonMapper;

/**
 * WS-3 direct invoice events share {@code billing-events} with the saga's replies. The saga must skip them: no
 * exception (it would end in the DLT), no dedupe row, no saga or projection call.
 */
class DirectInvoiceEventsToleranceTest {

    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final OrderSagaOrchestrator saga = mock(OrderSagaOrchestrator.class);
    final ProjectionHandler projections = mock(ProjectionHandler.class);
    final BlockedCompanyOrders blocked = mock(BlockedCompanyOrders.class);
    final RfqAwardService rfqAwards = mock(RfqAwardService.class);
    final SagaEventListener listener = new SagaEventListener(idempotent, saga, projections, blocked, rfqAwards,
            JsonMapper.builder().build());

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
    void directInvoiceEventsAreSkippedWithoutExceptionOrSagaCall() {
        for (String[] e : EVENTS) {
            String env = envelope(e[0], e[1], e[2]);
            assertThat(listener.handle(env)).as(e[0]).isFalse();
            assertThatCode(() -> listener.onBilling(new ConsumerRecord<>(Topics.BILLING_EVENTS, 0, 1L, "k", env)))
                    .as(e[0]).doesNotThrowAnyException();
        }
        verifyNoInteractions(idempotent, saga, projections, blocked, rfqAwards);
    }
}
