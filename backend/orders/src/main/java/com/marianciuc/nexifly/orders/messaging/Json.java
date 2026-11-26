package com.marianciuc.nexifly.orders.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** Null-safe readers for event payload fields (unknown/missing fields are tolerated, note 06 §1.6). */
public final class Json {

    private Json() {
    }

    public static boolean has(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return !v.isMissingNode() && !v.isNull();
    }

    public static String str(JsonNode node, String field) {
        return has(node, field) ? node.path(field).asString() : null;
    }

    public static UUID uuid(JsonNode node, String field) {
        String v = str(node, field);
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(v);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static Instant instant(JsonNode node, String field) {
        String v = str(node, field);
        return v == null || v.isBlank() ? null : Instant.parse(v);
    }

    public static boolean bool(JsonNode node, String field, boolean fallback) {
        return has(node, field) ? node.path(field).asBoolean() : fallback;
    }

    public static int integer(JsonNode node, String field, int fallback) {
        return has(node, field) ? node.path(field).asInt() : fallback;
    }

    /** Money is either {"amount":"12.34","currency":"PLN"} or a bare number/string. */
    public static BigDecimal money(JsonNode node, String field) {
        if (!has(node, field)) {
            return null;
        }
        JsonNode v = node.path(field);
        if (v.isObject()) {
            v = v.path("amount");
        }
        if (v.isMissingNode() || v.isNull()) {
            return null;
        }
        return new BigDecimal(v.asString());
    }
}
