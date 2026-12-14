package com.marianciuc.nexifly.billing.direct;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Validates an event payload against {@code docs/contracts/events/schemas/billing-events.schema.json}. The billing
 * test classpath has no JSON-schema library (and none is added for this), so this is a small validator of exactly the
 * keywords the generated schema uses: {@code $ref} (local and into common.schema.json), {@code type} (single or list),
 * {@code required}, {@code properties}, {@code items}, {@code anyOf}, {@code pattern}, {@code enum}, {@code minLength}.
 */
public final class DirectInvoiceEventSchema {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final JsonNode topic;
    private final JsonNode common;

    private DirectInvoiceEventSchema(JsonNode topic, JsonNode common) {
        this.topic = topic;
        this.common = common;
    }

    public static DirectInvoiceEventSchema load() throws Exception {
        Path dir = Path.of("..", "..", "docs", "contracts", "events", "schemas");
        if (!Files.isDirectory(dir)) {
            dir = Path.of("docs", "contracts", "events", "schemas");
        }
        return new DirectInvoiceEventSchema(JSON.readTree(Files.readString(dir.resolve("billing-events.schema.json"))),
                JSON.readTree(Files.readString(dir.resolve("common.schema.json"))));
    }

    /** True when the topic schema declares the event type. */
    public boolean declares(String eventType) {
        return topic.get("$defs").has(eventType);
    }

    /** Violations of the payload schema of {@code eventType}; empty when the payload is valid. */
    public List<String> validate(String eventType, JsonNode payload) {
        List<String> errors = new ArrayList<>();
        JsonNode schema = topic.get("$defs").get(eventType);
        if (schema == null) {
            errors.add("no schema for " + eventType);
            return errors;
        }
        check(schema, payload, "$", errors);
        return errors;
    }

    private JsonNode resolve(String ref) {
        JsonNode root = topic;
        String pointer = ref;
        if (ref.startsWith("common.schema.json")) {
            root = common;
            pointer = ref.substring("common.schema.json".length());
        }
        JsonNode node = root;
        for (String part : pointer.replaceFirst("^#/?", "").split("/")) {
            if (!part.isEmpty()) {
                node = node.get(part);
            }
        }
        return node;
    }

    private boolean valid(JsonNode schema, JsonNode value) {
        List<String> e = new ArrayList<>();
        check(schema, value, "$", e);
        return e.isEmpty();
    }

    private void check(JsonNode schema, JsonNode value, String at, List<String> errors) {
        if (schema.has("$ref")) {
            check(resolve(schema.get("$ref").asString()), value, at, errors);
            return;
        }
        if (schema.has("anyOf")) {
            for (JsonNode branch : schema.get("anyOf")) {
                if (valid(branch, value)) {
                    return;
                }
            }
            errors.add(at + ": matches none of anyOf, value " + value);
            return;
        }
        if (schema.has("type") && !typeMatches(schema.get("type"), value)) {
            errors.add(at + ": type " + schema.get("type") + " expected, value " + value);
            return;
        }
        if (value.isString()) {
            if (schema.has("pattern") && !Pattern.compile(schema.get("pattern").asString()).matcher(value.asString()).find()) {
                errors.add(at + ": '" + value.asString() + "' does not match " + schema.get("pattern").asString());
            }
            if (schema.has("minLength") && value.asString().length() < schema.get("minLength").asInt()) {
                errors.add(at + ": shorter than " + schema.get("minLength"));
            }
        }
        if (schema.has("enum")) {
            boolean found = false;
            for (JsonNode e : schema.get("enum")) {
                found |= e.equals(value);
            }
            if (!found) {
                errors.add(at + ": " + value + " not in enum");
            }
        }
        if (value.isObject()) {
            if (schema.has("required")) {
                for (JsonNode r : schema.get("required")) {
                    if (!value.has(r.asString())) {
                        errors.add(at + ": missing required " + r.asString());
                    }
                }
            }
            if (schema.has("properties")) {
                for (var it = schema.get("properties").properties().iterator(); it.hasNext();) {
                    var p = it.next();
                    if (value.has(p.getKey())) {
                        check(p.getValue(), value.get(p.getKey()), at + "." + p.getKey(), errors);
                    }
                }
            }
        }
        if (value.isArray() && schema.has("items")) {
            int i = 0;
            for (JsonNode item : value) {
                check(schema.get("items"), item, at + "[" + i++ + "]", errors);
            }
        }
    }

    private static boolean typeMatches(JsonNode type, JsonNode v) {
        if (type.isArray()) {
            for (JsonNode t : type) {
                if (typeMatches(t, v)) {
                    return true;
                }
            }
            return false;
        }
        return switch (type.asString()) {
            case "string" -> v.isString();
            case "integer" -> v.isIntegralNumber();
            case "number" -> v.isNumber();
            case "boolean" -> v.isBoolean();
            case "object" -> v.isObject();
            case "array" -> v.isArray();
            case "null" -> v.isNull();
            default -> false;
        };
    }
}
