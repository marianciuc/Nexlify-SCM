package com.marianciuc.nexifly.orders.contract;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * Reads the producer contracts from {@code docs/contracts/events/*.md} (the single source of truth for event payloads,
 * vault note 16 §1.3 / CT-*). A producer table is a Markdown table whose first header cell is {@code eventType} and
 * which has a column headed exactly {@code payload}; reply tables ("payload (orders reads these fields)") are the
 * consumer view and are ignored here.
 *
 * <p>Payload notation: {@code name*} = required (present and not {@code null}); {@code name*[{a*, b}]} = required
 * array whose elements are objects with required {@code a}; {@code name*{a*}} = required object; text in parentheses
 * and {@code : type} suffixes are comments.
 */
final class EventContractCatalog {

    /** Required fields of one object level; {@code nested} holds the spec of object / array-of-object fields. */
    record FieldSpec(String name, boolean required, FieldSpec.Kind kind, List<FieldSpec> nested) {
        enum Kind { SCALAR, OBJECT, ARRAY }
    }

    private static final Pattern NAME = Pattern.compile("^([A-Za-z][A-Za-z0-9]*)(\\*)?");
    private static final Pattern CELL_SPLIT = Pattern.compile("(?<!\\\\)\\|");

    private final Map<String, List<FieldSpec>> contracts = new LinkedHashMap<>();

    static EventContractCatalog load(Path dir, String... files) {
        EventContractCatalog catalog = new EventContractCatalog();
        for (String file : files) {
            try {
                catalog.parse(Files.readAllLines(dir.resolve(file)));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return catalog;
    }

    Map<String, List<FieldSpec>> contracts() {
        return contracts;
    }

    void parse(List<String> lines) {
        int payloadCol = -1;
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("|")) {
                payloadCol = -1;
                continue;
            }
            List<String> cells = cells(trimmed);
            if (cells.isEmpty()) {
                continue;
            }
            if (cells.getFirst().equals("eventType")) {
                payloadCol = cells.indexOf("payload");
                continue;
            }
            if (payloadCol < 0 || cells.getFirst().startsWith("---") || cells.size() <= payloadCol) {
                continue;
            }
            String eventType = cells.getFirst().replace("`", "").trim();
            if (eventType.matches("[A-Z][A-Za-z]+")) {
                contracts.put(eventType, parseFields(cells.get(payloadCol)));
            }
        }
    }

    private static List<String> cells(String row) {
        String inner = row.substring(1, row.endsWith("|") && row.length() > 1 ? row.length() - 1 : row.length());
        List<String> out = new ArrayList<>();
        for (String c : CELL_SPLIT.split(inner, -1)) {
            out.add(c.trim());
        }
        return out;
    }

    static List<FieldSpec> parseFields(String text) {
        List<FieldSpec> fields = new ArrayList<>();
        for (String part : splitTopLevel(text.replace("`", "").replace("\\|", "|"))) {
            String p = part.trim();
            Matcher m = NAME.matcher(p);
            if (!m.find()) {
                continue;
            }
            String rest = p.substring(m.end()).trim();
            FieldSpec.Kind kind = FieldSpec.Kind.SCALAR;
            List<FieldSpec> nested = List.of();
            if (rest.startsWith("[{")) {
                kind = FieldSpec.Kind.ARRAY;
                nested = parseFields(enclosed(rest.substring(1), '{', '}'));
            } else if (rest.startsWith("[")) {
                kind = FieldSpec.Kind.ARRAY;
            } else if (rest.startsWith("{")) {
                kind = FieldSpec.Kind.OBJECT;
                nested = parseFields(enclosed(rest, '{', '}'));
            }
            fields.add(new FieldSpec(m.group(1), m.group(2) != null, kind, nested));
        }
        return fields;
    }

    private static String enclosed(String s, char open, char close) {
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == open) {
                depth++;
            } else if (c == close && --depth == 0) {
                return s.substring(1, i);
            }
        }
        return s.substring(1);
    }

    private static List<String> splitTopLevel(String s) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '[' || c == '{' || c == '(') {
                depth++;
            } else if (c == ']' || c == '}' || c == ')') {
                depth--;
            } else if (c == ',' && depth == 0) {
                parts.add(s.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(s.substring(start));
        return parts;
    }

    /** Violations of {@code spec} in {@code payload}; empty when the payload satisfies the contract. */
    static List<String> violations(String path, List<FieldSpec> spec, JsonNode payload) {
        List<String> out = new ArrayList<>();
        for (FieldSpec f : spec) {
            JsonNode v = payload.get(f.name());
            String where = path + "." + f.name();
            if (v == null || v.isNull()) {
                if (f.required()) {
                    out.add(where + " is required");
                }
                continue;
            }
            switch (f.kind()) {
                case OBJECT -> {
                    if (!v.isObject()) {
                        out.add(where + " must be an object");
                    } else {
                        out.addAll(violations(where, f.nested(), v));
                    }
                }
                case ARRAY -> {
                    if (!v.isArray()) {
                        out.add(where + " must be an array");
                    } else {
                        for (int i = 0; i < v.size(); i++) {
                            out.addAll(violations(where + "[" + i + "]", f.nested(), v.get(i)));
                        }
                    }
                }
                case SCALAR -> { }
            }
        }
        return out;
    }
}
