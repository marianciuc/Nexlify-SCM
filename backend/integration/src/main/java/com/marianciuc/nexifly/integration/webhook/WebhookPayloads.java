package com.marianciuc.nexifly.integration.webhook;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Public, stable webhook schema {@code nexlify.webhook.v1} (spec 24 §6): internal envelope fields
 * (causationId, correlationId, producer) never leave the platform.
 */
public final class WebhookPayloads {

    public static final String SCHEMA = "nexlify.webhook.v1";

    private WebhookPayloads() {
    }

    public static Map<String, Object> envelope(UUID eventId, String type, Instant occurredAt, Object data) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schema", SCHEMA);
        body.put("id", eventId.toString());
        body.put("type", type);
        body.put("occurredAt", occurredAt.toString());
        body.put("data", data);
        return body;
    }

    /** Sample data for "Send test" (DLG-813). */
    public static Map<String, Object> sample(String type) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("test", true);
        switch (type) {
            case "order.status_changed" -> {
                data.put("orderNumber", "ZAM/2026/11/0001");
                data.put("from", "PAID");
                data.put("to", "IN_PROCESSING");
            }
            case "invoice.issued" -> {
                data.put("invoiceNumber", "FV/2026/11/0001");
                data.put("kind", "GOODS");
                data.put("gross", Map.of("amount", "1230.00", "currency", "PLN"));
            }
            case "shipment.delivered" -> {
                data.put("orderNumber", "ZAM/2026/11/0001");
                data.put("inFull", true);
                data.put("withinWindow", true);
            }
            case "rfq.awarded" -> data.put("rfqNumber", "RFQ/2026/11/0001");
            default -> { }
        }
        return data;
    }
}
