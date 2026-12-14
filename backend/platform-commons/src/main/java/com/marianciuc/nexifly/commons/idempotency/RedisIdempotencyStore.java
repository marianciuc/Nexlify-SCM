package com.marianciuc.nexifly.commons.idempotency;

import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link IdempotencyStore} on Redis: one JSON string per scope under {@code nexlify:idem:<scopeId>}, reserved with
 * {@code SET NX PX} and expiring by Redis TTL.
 */
public class RedisIdempotencyStore implements IdempotencyStore {

    static final String PREFIX = "nexlify:idem:";
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final StringRedisTemplate redis;

    public RedisIdempotencyStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Optional<IdempotencyRecord> reserve(IdempotencyScope scope, String requestHash, Duration lockTimeout) {
        String key = PREFIX + scope.id();
        String value = encode(new IdempotencyRecord(requestHash, null));
        for (int attempt = 0; attempt < 2; attempt++) {
            if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, value, lockTimeout))) {
                return Optional.empty();
            }
            String existing = redis.opsForValue().get(key);
            if (existing != null) {
                return Optional.of(decode(existing));
            }
        }
        return Optional.of(new IdempotencyRecord(requestHash, null));
    }

    @Override
    public void complete(IdempotencyScope scope, String requestHash, StoredResponse response, Duration ttl) {
        redis.opsForValue().set(PREFIX + scope.id(), encode(new IdempotencyRecord(requestHash, response)), ttl);
    }

    @Override
    public void release(IdempotencyScope scope) {
        redis.delete(PREFIX + scope.id());
    }

    static String encode(IdempotencyRecord record) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("requestHash", record.requestHash());
        StoredResponse response = record.response();
        if (response != null) {
            map.put("status", response.status());
            map.put("contentType", response.contentType());
            map.put("location", response.location());
            map.put("body", Base64.getEncoder().encodeToString(response.body()));
        }
        return MAPPER.writeValueAsString(map);
    }

    static IdempotencyRecord decode(String json) {
        JsonNode node = MAPPER.readTree(json);
        StoredResponse response = null;
        if (node.hasNonNull("status")) {
            response = new StoredResponse(node.get("status").asInt(), text(node, "contentType"),
                    text(node, "location"), Base64.getDecoder().decode(node.get("body").asString()));
        }
        return new IdempotencyRecord(node.get("requestHash").asString(), response);
    }

    private static String text(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asString() : null;
    }
}
