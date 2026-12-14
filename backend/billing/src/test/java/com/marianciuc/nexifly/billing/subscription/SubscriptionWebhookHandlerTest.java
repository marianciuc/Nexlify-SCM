package com.marianciuc.nexifly.billing.subscription;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SubscriptionWebhookHandlerTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final SubscriptionCheckoutService service = mock(SubscriptionCheckoutService.class);
    private final SubscriptionWebhookHandler handler = new SubscriptionWebhookHandler(service);
    private final UUID id = UUID.randomUUID();

    private JsonNode ev(String object) {
        return json.readTree("{\"data\":{\"object\":" + object + "}}");
    }

    private JsonNode session(String status) {
        return ev("{\"payment_status\":\"" + status + "\",\"subscription\":\"sub_1\",\"metadata\":{\"subscriptionCheckoutId\":\"" + id + "\"}}");
    }

    @Test
    void sessionEventsAreOursOnlyWithTheCheckoutMetadata() {
        assertThat(handler.handles("checkout.session.completed", session("paid"))).isTrue();
        assertThat(handler.handles("checkout.session.completed", ev("{\"metadata\":{\"paymentId\":\"x\"}}"))).isFalse();
        assertThat(handler.handles("charge.refunded", ev("{}"))).isFalse();
    }

    @Test
    void paidSessionActivatesAndUnpaidOneDoesNot() {
        handler.handle("checkout.session.completed", session("paid"));
        verify(service).markPaid(id, "sub_1", null);
        handler.handle("checkout.session.async_payment_succeeded", session("no_payment_required"));
        handler.handle("checkout.session.completed", session("unpaid"));
        verify(service, org.mockito.Mockito.times(2)).markPaid(any(), any(), any());
    }

    @Test
    void failedAndExpiredSessionsCloseTheCheckout() {
        handler.handle("checkout.session.async_payment_failed", session("unpaid"));
        verify(service).close(id, SubscriptionCheckout.FAILED, "PAYMENT_FAILED");
        handler.handle("checkout.session.expired", session("unpaid"));
        verify(service).close(id, SubscriptionCheckout.EXPIRED, "EXPIRED");
        handler.handle("checkout.session.expired", ev("{\"metadata\":{\"subscriptionCheckoutId\":\"not-a-uuid\"}}"));
        verify(service, never()).close(eq(null), any(), any());
    }

    @Test
    void subscriptionEventsNeedAKnownSubscription() {
        when(service.knownSubscription("sub_1")).thenReturn(true);
        JsonNode invoice = ev("{\"subscription\":\"sub_1\",\"lines\":{\"data\":[{\"period\":{\"end\":1800000000}}]}}");
        assertThat(handler.handles("invoice.paid", invoice)).isTrue();
        assertThat(handler.handles("invoice.paid", ev("{\"subscription\":\"sub_other\"}"))).isFalse();

        handler.handle("invoice.paid", invoice);
        verify(service).renewed("sub_1", Instant.ofEpochSecond(1800000000L));
        handler.handle("invoice.payment_succeeded", ev("{\"parent\":{\"subscription_details\":{\"subscription\":\"sub_1\"}}}"));
        verify(service).renewed("sub_1", null);
        handler.handle("invoice.payment_failed", invoice);
        verify(service).renewalFailed("sub_1", "RENEWAL_PAYMENT_FAILED");
        handler.handle("customer.subscription.deleted", ev("{\"id\":\"sub_1\"}"));
        verify(service).canceled("sub_1");
        assertThat(SubscriptionWebhookHandler.subscriptionId("customer.subscription.deleted", ev("{\"id\":\"sub_2\"}").path("data").path("object")))
                .isEqualTo("sub_2");
    }
}
