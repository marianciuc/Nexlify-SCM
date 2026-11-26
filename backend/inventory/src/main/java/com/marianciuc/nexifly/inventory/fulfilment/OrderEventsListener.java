package com.marianciuc.nexifly.inventory.fulfilment;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.inventory.common.JsonText;
import jakarta.persistence.EntityManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * order-events → order metadata of the picking queue (vault 06 §4.1). {@code OrderSubmitted} carries orderNumber,
 * buyerCompanyId, sellerCompanyId and deliveryWindow{from,to}; buyerName / deliveryCity are taken when present
 * (missing fields are tolerated). {@code OrderCancelled} hides open queue rows.
 */
@Slf4j
@Component
public class OrderEventsListener {

    static final String GROUP = "inventory-fulfilment";

    private final IdempotentConsumer idempotent;
    private final FulfilmentOrderRefRepository refs;
    private final FulfilmentOrderRepository orders;
    private final FulfilmentService service;
    private final EntityManager em;
    private final Clock clock;

    public OrderEventsListener(IdempotentConsumer idempotent, FulfilmentOrderRefRepository refs,
                               FulfilmentOrderRepository orders, FulfilmentService service, EntityManager em,
                               Clock clock) {
        this.idempotent = idempotent;
        this.refs = refs;
        this.orders = orders;
        this.service = service;
        this.em = em;
        this.clock = clock;
    }

    @KafkaListener(topics = "order-events", groupId = GROUP)
    public void onMessage(String message) {
        JsonNode envelope = JsonText.mapper().readTree(message);
        String type = text(envelope, "eventType");
        UUID eventId = uuid(text(envelope, "eventId"));
        JsonNode payload = envelope.path("payload");
        UUID orderId = uuid(text(payload, "orderId"));
        if (eventId == null || orderId == null || type == null) {
            return;
        }
        switch (type) {
            case "OrderSubmitted", "OrderPaid", "OrderCancelled" ->
                    idempotent.runOnce(eventId, GROUP, () -> apply(type, orderId, payload));
            case "OrderStatusChanged" -> {
                if ("CANCELLED".equals(text(payload, "to"))) {
                    idempotent.runOnce(eventId, GROUP, () -> apply("OrderCancelled", orderId, payload));
                }
            }
            default -> {
                // not relevant for the queue
            }
        }
    }

    /** Upserts the order reference and refreshes existing queue rows. Runs inside the idempotent transaction. */
    void apply(String type, UUID orderId, JsonNode payload) {
        Instant now = clock.instant();
        FulfilmentOrderRef ref = refs.findById(orderId).orElse(null);
        boolean created = ref == null;
        if (created) {
            ref = new FulfilmentOrderRef();
            ref.setOrderId(orderId);
        }
        if ("OrderCancelled".equals(type)) {
            ref.setCancelled(true);
        } else {
            ref.setOrderNumber(firstText(payload, "orderNumber", "number", ref.getOrderNumber()));
            UUID buyer = uuid(text(payload, "buyerCompanyId"));
            if (buyer != null) {
                ref.setBuyerCompanyId(buyer);
            }
            ref.setBuyerName(firstText(payload, "buyerName", "buyerCompanyName", ref.getBuyerName()));
            JsonNode window = payload.path("deliveryWindow");
            Instant from = instant(firstText(window, "from", "start", null));
            Instant to = instant(firstText(window, "to", "end", null));
            if (from != null) {
                ref.setDeliveryStart(from);
                ref.setDeliveryEnd(to != null ? to : from);
            }
            String city = text(payload, "deliveryCity");
            if (city == null) {
                city = firstText(payload.path("deliveryAddress"), "city", null, null);
            }
            if (city == null) {
                city = firstText(payload.path("location"), "city", null, null);
            }
            if (city != null) {
                ref.setDeliveryCity(city);
            }
        }
        ref.setUpdatedAt(now);
        if (created) {
            em.persist(ref);
        }
        for (FulfilmentOrder o : orders.findByOrderId(orderId)) {
            if (ref.isCancelled()) {
                if (o.getStatus() == FulfilmentOrder.Status.PAID || o.getStatus() == FulfilmentOrder.Status.IN_PROCESSING) {
                    o.setStatus(FulfilmentOrder.Status.CANCELLED);
                    o.setUpdatedAt(now);
                }
            } else {
                service.applyRef(o, ref, now);
            }
        }
        log.debug("order-events {} applied to order {}", type, orderId);
    }

    static String firstText(JsonNode node, String a, String b, String fallback) {
        String v = text(node, a);
        if (v == null && b != null) {
            v = text(node, b);
        }
        return v != null && !v.isBlank() ? v : fallback;
    }

    static String text(JsonNode node, String field) {
        if (node == null || field == null) {
            return null;
        }
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() || v.isContainer() ? null : v.asString();
    }

    static UUID uuid(String raw) {
        try {
            return raw == null ? null : UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static Instant instant(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw).toInstant();
        } catch (RuntimeException e) {
            try {
                return Instant.parse(raw);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }
}
