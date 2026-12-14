package com.marianciuc.nexifly.inventory.common;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** JSON (de)serialisation of the TEXT JSON columns (params, tiers, attributes, …). */
public final class JsonText {

    private static final JsonMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    private JsonText() {
    }

    public static String write(Object value) {
        return MAPPER.writeValueAsString(value);
    }

    public static <T> T read(String json, TypeReference<T> type, T fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        return MAPPER.readValue(json, type);
    }

    public static JsonMapper mapper() {
        return MAPPER;
    }
}
