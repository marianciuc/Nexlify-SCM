package com.marianciuc.nexifly.notification.routing;

import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** Envelope v1 (note 06 §3) as seen by the router. */
public record DomainEvent(UUID eventId, String topic, String eventType, UUID tenantId, JsonNode payload) {

    public String text(String field) {
        JsonNode n = payload == null ? null : payload.get(field);
        if (n == null || n.isNull() || n.isMissingNode()) {
            return null;
        }
        String s = n.isValueNode() ? n.asString() : n.toString();
        return s == null || s.isBlank() ? null : s;
    }

    public UUID uuid(String field) {
        String s = text(field);
        if (s == null) {
            return null;
        }
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** First non-null of several fields. */
    public String first(String... fields) {
        for (String f : fields) {
            String v = text(f);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    public UUID firstUuid(String... fields) {
        for (String f : fields) {
            UUID v = uuid(f);
            if (v != null) {
                return v;
            }
        }
        return null;
    }
}
