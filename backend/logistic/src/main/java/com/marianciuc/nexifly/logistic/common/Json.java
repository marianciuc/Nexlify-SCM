package com.marianciuc.nexifly.logistic.common;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** JSON text columns and event payloads (Jackson 3, unchecked exceptions). */
@Component
public class Json {

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };

    private final ObjectMapper mapper;

    public Json(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public String write(Object value) {
        return mapper.writeValueAsString(value);
    }

    public <T> T read(String json, Class<T> type) {
        return json == null || json.isBlank() ? null : mapper.readValue(json, type);
    }

    public <T> T read(String json, TypeReference<T> type) {
        return json == null || json.isBlank() ? null : mapper.readValue(json, type);
    }

    public JsonNode tree(String json) {
        return mapper.readTree(json);
    }

    public <T> T convert(Object value, Class<T> type) {
        return mapper.convertValue(value, type);
    }

    public List<String> strings(String json) {
        List<String> list = read(json, STRINGS);
        return list == null ? new ArrayList<>() : new ArrayList<>(list);
    }

    public List<UUID> uuids(String json) {
        return strings(json).stream().map(UUID::fromString).toList();
    }

    public ObjectMapper mapper() {
        return mapper;
    }
}
