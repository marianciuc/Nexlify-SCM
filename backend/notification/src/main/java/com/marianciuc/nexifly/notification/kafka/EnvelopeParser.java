package com.marianciuc.nexifly.notification.kafka;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.marianciuc.nexifly.notification.routing.DomainEvent;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads envelope v1 (note 06 §3). Tolerates legacy flat messages (no {@code payload}: the root is the payload) and a
 * missing {@code eventId} (then a stable id from topic/partition/offset, so redelivery stays idempotent).
 */
@Component
public class EnvelopeParser {

    private final JsonMapper json;

    public EnvelopeParser(JsonMapper json) {
        this.json = json;
    }

    public DomainEvent parse(ConsumerRecord<String, String> record) {
        JsonNode root = json.readTree(record.value());
        JsonNode payload = root.has("payload") && root.get("payload").isObject() ? root.get("payload") : root;
        String eventType = text(root, "eventType");
        if (eventType == null) {
            eventType = header(record, "eventType");
        }
        UUID eventId = uuid(text(root, "eventId"));
        if (eventId == null) {
            eventId = uuid(header(record, "eventId"));
        }
        if (eventId == null) {
            eventId = UUID.nameUUIDFromBytes((record.topic() + ":" + record.partition() + ":" + record.offset())
                    .getBytes(StandardCharsets.UTF_8));
        }
        return new DomainEvent(eventId, record.topic(), eventType, uuid(text(root, "tenantId")), payload);
    }

    private static String text(JsonNode node, String field) {
        JsonNode n = node.get(field);
        return n == null || n.isNull() ? null : n.asString();
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header h = record.headers().lastHeader(name);
        return h == null || h.value() == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }

    private static UUID uuid(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(s.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
