package com.marianciuc.nexifly.billing.financing;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.payment.WebhookEventHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** A paid Checkout carrying {@code metadata.agreementId} repays the agreement — the only non-simulated way to REPAID. */
@Component
@RequiredArgsConstructor
public class FinancingWebhookHandler implements WebhookEventHandler {

    private static final Set<String> PAID = Set.of("checkout.session.completed", "checkout.session.async_payment_succeeded");

    private final FinancingService service;

    @Override
    public boolean handles(String eventType, JsonNode event) {
        JsonNode meta = event.path("data").path("object").path("metadata");
        return (PAID.contains(eventType) || "checkout.session.expired".equals(eventType)
                || "checkout.session.async_payment_failed".equals(eventType)) && text(meta, "agreementId") != null;
    }

    @Override
    public void handle(String eventType, JsonNode event) {
        JsonNode obj = event.path("data").path("object");
        if (!PAID.contains(eventType) || !"paid".equals(text(obj, "payment_status"))) {
            return;
        }
        UUID id;
        try {
            id = UUID.fromString(text(obj.path("metadata"), "agreementId"));
        } catch (IllegalArgumentException e) {
            return;
        }
        BigDecimal paid = obj.path("amount_total").isNumber() ? Amounts.fromMinor(obj.path("amount_total").asLong()) : null;
        service.repaidByProvider(id, paid);
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() || v.isObject() ? null : v.asString();
    }
}
