package com.marianciuc.nexifly.billing.subscription;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.billing.payment.WebhookEventHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Stripe events of plan subscriptions: {@code checkout.session.*} of a subscription-mode session (recognised by
 * {@code metadata.subscriptionCheckoutId}), {@code invoice.paid} / {@code invoice.payment_failed} (renewals) and
 * {@code customer.subscription.deleted}. The plan is activated only here (or by the simulated outcome), never on redirect.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SubscriptionWebhookHandler implements WebhookEventHandler {

    private static final Set<String> SESSION_EVENTS = Set.of("checkout.session.completed",
            "checkout.session.async_payment_succeeded", "checkout.session.async_payment_failed", "checkout.session.expired");
    private static final Set<String> SUBSCRIPTION_EVENTS = Set.of("invoice.paid", "invoice.payment_succeeded",
            "invoice.payment_failed", "customer.subscription.deleted");

    private final SubscriptionCheckoutService service;

    @Override
    public boolean handles(String eventType, JsonNode event) {
        JsonNode obj = event.path("data").path("object");
        if (SESSION_EVENTS.contains(eventType)) {
            return text(obj.path("metadata"), "subscriptionCheckoutId") != null;
        }
        return SUBSCRIPTION_EVENTS.contains(eventType) && service.knownSubscription(subscriptionId(eventType, obj));
    }

    @Override
    public void handle(String eventType, JsonNode event) {
        JsonNode obj = event.path("data").path("object");
        if (SESSION_EVENTS.contains(eventType)) {
            UUID checkoutId = uuid(text(obj.path("metadata"), "subscriptionCheckoutId"));
            if (checkoutId == null) {
                return;
            }
            switch (eventType) {
                case "checkout.session.completed", "checkout.session.async_payment_succeeded" -> {
                    if ("paid".equals(text(obj, "payment_status")) || "no_payment_required".equals(text(obj, "payment_status"))) {
                        service.markPaid(checkoutId, text(obj, "subscription"), null);
                    }
                }
                case "checkout.session.async_payment_failed" -> service.close(checkoutId, SubscriptionCheckout.FAILED, "PAYMENT_FAILED");
                default -> service.close(checkoutId, SubscriptionCheckout.EXPIRED, "EXPIRED");
            }
            return;
        }
        String sub = subscriptionId(eventType, obj);
        switch (eventType) {
            case "invoice.paid", "invoice.payment_succeeded" -> service.renewed(sub, periodEnd(obj));
            case "invoice.payment_failed" -> service.renewalFailed(sub, "RENEWAL_PAYMENT_FAILED");
            default -> service.canceled(sub);
        }
    }

    /** {@code invoice.subscription} (older API versions) or {@code invoice.parent.subscription_details.subscription}. */
    static String subscriptionId(String eventType, JsonNode obj) {
        if ("customer.subscription.deleted".equals(eventType)) {
            return text(obj, "id");
        }
        String direct = text(obj, "subscription");
        return direct != null ? direct : text(obj.path("parent").path("subscription_details"), "subscription");
    }

    private static Instant periodEnd(JsonNode invoice) {
        JsonNode lines = invoice.path("lines").path("data");
        if (lines.isArray() && !lines.isEmpty()) {
            JsonNode end = lines.get(0).path("period").path("end");
            if (end.isNumber()) {
                return Instant.ofEpochSecond(end.asLong());
            }
        }
        return null;
    }

    private static UUID uuid(String raw) {
        try {
            return raw == null ? null : UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() || v.isObject() ? null : v.asString();
    }
}
