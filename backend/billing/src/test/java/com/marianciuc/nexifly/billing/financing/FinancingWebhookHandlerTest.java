package com.marianciuc.nexifly.billing.financing;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class FinancingWebhookHandlerTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final FinancingService service = mock(FinancingService.class);
    private final FinancingWebhookHandler handler = new FinancingWebhookHandler(service);
    private final UUID id = UUID.randomUUID();

    private JsonNode session(String status, String agreement, long total) {
        return json.readTree("{\"data\":{\"object\":{\"payment_status\":\"" + status + "\",\"amount_total\":" + total
                + ",\"metadata\":{\"agreementId\":" + (agreement == null ? "null" : "\"" + agreement + "\"") + "}}}}");
    }

    @Test
    void handlesOnlySessionEventsCarryingAnAgreementId() {
        assertThat(handler.handles("checkout.session.completed", session("paid", id.toString(), 1))).isTrue();
        assertThat(handler.handles("checkout.session.expired", session("unpaid", id.toString(), 1))).isTrue();
        assertThat(handler.handles("checkout.session.completed", session("paid", null, 1))).isFalse();
        assertThat(handler.handles("charge.refunded", session("paid", id.toString(), 1))).isFalse();
    }

    @Test
    void aPaidSessionRepaysWithTheProviderAmount() {
        handler.handle("checkout.session.completed", session("paid", id.toString(), 50000));
        verify(service).repaidByProvider(id, new BigDecimal("500.00"));
    }

    @Test
    void unpaidExpiredAndMalformedEventsDoNotRepay() {
        handler.handle("checkout.session.completed", session("unpaid", id.toString(), 50000));
        handler.handle("checkout.session.expired", session("unpaid", id.toString(), 50000));
        handler.handle("checkout.session.completed", session("paid", "not-a-uuid", 50000));
        verify(service, never()).repaidByProvider(any(), any());
    }

    @Test
    void asyncSuccessAlsoRepaysAndAmountMayBeMissing() {
        handler.handle("checkout.session.async_payment_succeeded",
                json.readTree("{\"data\":{\"object\":{\"payment_status\":\"paid\",\"metadata\":{\"agreementId\":\"" + id + "\"}}}}"));
        verify(service).repaidByProvider(id, null);
    }
}
