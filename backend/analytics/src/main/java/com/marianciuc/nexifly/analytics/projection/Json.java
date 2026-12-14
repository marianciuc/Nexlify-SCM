package com.marianciuc.nexifly.analytics.projection;

import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Tolerant readers for event payloads: producers of other lanes may send money as {@code {"amount","currency"}},
 * a decimal string or a number, and may use alternative field names. Missing or malformed values become null.
 */
public final class Json {

    private Json() {
    }

    /** First present, non-null field among {@code names}. */
    public static JsonNode field(JsonNode node, String... names) {
        if (node == null) {
            return null;
        }
        for (String name : names) {
            JsonNode value = node.get(name);
            if (value != null && !value.isNull() && !value.isMissingNode()) {
                return value;
            }
        }
        return null;
    }

    public static String text(JsonNode node, String... names) {
        JsonNode value = field(node, names);
        if (value == null) {
            return null;
        }
        if (value.isObject() || value.isArray()) {
            return null;
        }
        String text = value.asString();
        return text == null || text.isBlank() ? null : text;
    }

    public static UUID uuid(JsonNode node, String... names) {
        String text = text(node, names);
        if (text == null) {
            return null;
        }
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Money or plain decimal: object {@code {amount}}, string or number. */
    public static BigDecimal decimal(JsonNode node, String... names) {
        JsonNode value = field(node, names);
        if (value == null) {
            return null;
        }
        if (value.isObject()) {
            value = field(value, "amount", "value", "net");
            if (value == null) {
                return null;
            }
        }
        if (value.isNumber()) {
            return value.decimalValue();
        }
        try {
            String text = value.asString();
            return text == null || text.isBlank() ? null : new BigDecimal(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static Integer integer(JsonNode node, String... names) {
        BigDecimal value = decimal(node, names);
        return value == null ? null : value.intValue();
    }

    public static Boolean bool(JsonNode node, String... names) {
        JsonNode value = field(node, names);
        if (value == null) {
            return null;
        }
        if (value.isBoolean()) {
            return value.booleanValue();
        }
        String text = value.asString();
        return text == null ? null : Boolean.parseBoolean(text.trim());
    }

    /** ISO instant, offset date-time or plain date (start of day UTC). */
    public static Instant instant(JsonNode node, String... names) {
        String text = text(node, names);
        if (text == null) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (RuntimeException ignored) {
            // fall through
        }
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (RuntimeException ignored) {
            // fall through
        }
        try {
            return LocalDate.parse(text).atStartOfDay().toInstant(ZoneOffset.UTC);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static LocalDate date(JsonNode node, String... names) {
        String text = text(node, names);
        if (text == null) {
            return null;
        }
        try {
            return LocalDate.parse(text.length() > 10 ? text.substring(0, 10) : text);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
