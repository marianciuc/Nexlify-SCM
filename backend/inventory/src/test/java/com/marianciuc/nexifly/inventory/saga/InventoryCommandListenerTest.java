package com.marianciuc.nexifly.inventory.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;

/**
 * Dispatch of {@code inventory-commands} strictly by envelope {@code eventType} (finding F-12): every command type
 * reaches its service method through the idempotent consumer, malformed or unknown envelopes never do.
 */
class InventoryCommandListenerTest {

    ReservationService service;
    IdempotentConsumer idempotent;
    InventoryCommandListener listener;

    final UUID orderId = UUID.randomUUID();
    final UUID reservationId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = mock(ReservationService.class);
        idempotent = mock(IdempotentConsumer.class);
        when(idempotent.runOnce(any(), eq(InventoryCommandListener.GROUP), any())).thenAnswer(i -> {
            i.<Runnable>getArgument(2).run();
            return true;
        });
        listener = new InventoryCommandListener(service, idempotent);
    }

    String envelope(String type, String payload) {
        return """
                {"eventId":"%s","eventType":"%s","payload":%s,"extra":1}""".formatted(UUID.randomUUID(), type, payload);
    }

    @Test
    void reserveStockIsDispatched() {
        listener.onMessage(envelope("ReserveStock", """
                {"orderId":"%s","sellerCompanyId":"%s","lines":[{"offerId":"%s","qty":3}],"unknown":true}"""
                .formatted(orderId, UUID.randomUUID(), UUID.randomUUID())));
        ArgumentCaptor<SagaCommands.ReserveStock> cmd = ArgumentCaptor.forClass(SagaCommands.ReserveStock.class);
        verify(service).reserve(cmd.capture());
        assertThat(cmd.getValue().orderId()).isEqualTo(orderId);
        assertThat(cmd.getValue().lines()).singleElement().satisfies(l -> assertThat(l.qty()).isEqualTo(3));
    }

    @Test
    void confirmConsumeReleaseAreDispatched() {
        String ids = "{\"orderId\":\"%s\",\"reservationId\":\"%s\"}".formatted(orderId, reservationId);
        listener.onMessage(envelope("ConfirmReservation", ids));
        listener.onMessage(envelope("ConsumeStock", ids));
        listener.onMessage(envelope("ReleaseReservation", ids));

        verify(service).confirm(new SagaCommands.ConfirmReservation(orderId, reservationId));
        verify(service).consume(new SagaCommands.ConsumeStock(orderId, reservationId, null, null, null, null));
        verify(service).release(new SagaCommands.ReleaseReservation(orderId, reservationId, null));
    }

    @Test
    @DisplayName("a duplicate eventId is not processed again (IdempotentConsumer says no)")
    void duplicateIsSkipped() {
        when(idempotent.runOnce(any(), any(), any())).thenReturn(false);
        listener.onMessage(envelope("ReleaseReservation", "{\"orderId\":\"%s\"}".formatted(orderId)));
        verify(idempotent).runOnce(any(), eq("inventory"), any());
        verifyNoInteractions(service);
    }

    @Test
    void unknownTypeIsIgnored() {
        listener.onMessage(envelope("Whatever", "{\"items\":[1]}"));
        verifyNoInteractions(service, idempotent);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not json",
            "{\"eventType\":\"ReserveStock\",\"payload\":{}}",
            "{\"eventId\":\"00000000-0000-0000-0000-000000000001\",\"payload\":{}}",
            "{\"eventId\":\"00000000-0000-0000-0000-000000000001\",\"eventType\":\"ReserveStock\"}"})
    @DisplayName("unparseable envelopes or ones without eventId/eventType/payload are skipped")
    void malformedEnvelopesAreSkipped(String message) {
        listener.onMessage(message);
        verifyNoInteractions(service, idempotent);
        verify(service, never()).reserve(any());
    }
}
