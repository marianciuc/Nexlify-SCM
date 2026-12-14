package com.marianciuc.nexifly.billing.payment;

import tools.jackson.databind.JsonNode;

/**
 * Extension point of {@link StripeWebhookService}: a feature (Connect accounts, plan subscriptions) handles its own Stripe
 * event types. Called inside the webhook transaction after the event id was recorded (exactly once per event).
 */
public interface WebhookEventHandler {

    boolean handles(String eventType, JsonNode event);

    /** @param event the whole Stripe event ({@code id}, {@code type}, {@code account}, {@code data.object}) */
    void handle(String eventType, JsonNode event);
}
