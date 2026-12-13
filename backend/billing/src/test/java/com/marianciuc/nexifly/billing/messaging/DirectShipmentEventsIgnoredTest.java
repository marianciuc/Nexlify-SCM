package com.marianciuc.nexifly.billing.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.billing.commission.CommissionService;
import com.marianciuc.nexifly.billing.invoice.InvoiceService;
import com.marianciuc.nexifly.billing.payment.RefundService;
import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;

import tools.jackson.databind.json.JsonMapper;

/** WS-6 §5.10: only TRANSFER shipments are billed; DIRECT and partner-carried ORDER shipments change nothing. */
class DirectShipmentEventsIgnoredTest {

    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final InvoiceService invoices = mock(InvoiceService.class);
    final RefundService refunds = mock(RefundService.class);
    final CommissionService commissions = mock(CommissionService.class);
    final BillingMessageListener listener = new BillingMessageListener(idempotent, JsonMapper.builder().build(),
            invoices, refunds, commissions);

    private boolean handle(String type, String kind) {
        return listener.handle("""
                {"eventId":"%s","eventType":"%s","tenantId":"00000000-0000-0000-0000-000000000030",
                 "payload":{"kind":"%s","carrierCompanyId":"00000000-0000-0000-0000-000000000030",
                 "carrierKind":"PARTNER","shipmentId":"%s"}}""".formatted(UUID.randomUUID(), type, kind, UUID.randomUUID()));
    }

    @Test
    void directShipmentEventsIgnored() {
        assertThat(handle("ShipmentDelivered", "DIRECT")).isFalse();
        assertThat(handle("ShipmentDelivered", "ORDER")).isFalse();
        verifyNoInteractions(idempotent, invoices, refunds, commissions);
    }

    @Test
    void transferDeliveryIsStillHandled() { // control: the skip is specific to non-TRANSFER kinds
        handle("ShipmentDelivered", "TRANSFER");
        org.mockito.Mockito.verify(idempotent).runOnce(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }
}
