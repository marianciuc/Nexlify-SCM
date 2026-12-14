package com.marianciuc.nexifly.integration.apikey;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Redis side of API-key login (WS-0b, same pattern as the users session store that the gateway reads):
 * <ul>
 *   <li>{@code apikey:v1:<sha256 of the key>} → {@link ApiKeyEntry} JSON. The gateway looks the key up here; no
 *       network call to this service per request. Deleting the entry revokes the key at once.</li>
 *   <li>{@code apikey:lastused} (hash) → connection id → epoch millis, written by the gateway on every use and
 *       flushed to {@code connections.last_used_at} by {@code ApiKeySync}.</li>
 * </ul>
 * Postgres stays the source of truth; {@code ApiKeySync} re-publishes everything periodically, so a flushed Redis
 * heals within one reconcile interval.
 */
@Component
public class ApiKeyRegistry {

    public static final String KEY_PREFIX = "apikey:v1:";
    public static final String LAST_USED = "apikey:lastused";

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public ApiKeyRegistry(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    /** @param ttl {@code null} = no expiry (the reconcile job and explicit removal govern the entry) */
    public void put(String keyHash, ApiKeyEntry entry, Duration ttl) {
        String value = json.writeValueAsString(entry);
        if (ttl == null) {
            redis.opsForValue().set(KEY_PREFIX + keyHash, value);
        } else if (!ttl.isNegative() && !ttl.isZero()) {
            redis.opsForValue().set(KEY_PREFIX + keyHash, value, ttl);
        } else {
            remove(keyHash);
        }
    }

    public void remove(String keyHash) {
        if (keyHash != null) {
            redis.delete(KEY_PREFIX + keyHash);
        }
    }

    /** Hashes currently published (SCAN, never KEYS). */
    public Set<String> publishedHashes() {
        Set<String> hashes = new HashSet<>();
        try (Cursor<String> cursor = redis.scan(ScanOptions.scanOptions().match(KEY_PREFIX + "*").count(500).build())) {
            cursor.forEachRemaining(k -> hashes.add(k.substring(KEY_PREFIX.length())));
        }
        return hashes;
    }

    /** connection id → epoch millis of the last gateway-side use not yet flushed to the database. */
    public Map<String, Long> lastUsed() {
        Map<String, Long> out = new HashMap<>();
        redis.<String, String>opsForHash().entries(LAST_USED).forEach((id, ms) -> {
            try {
                out.put(id, Long.parseLong(ms));
            } catch (NumberFormatException ignored) {
                redis.opsForHash().delete(LAST_USED, id);
            }
        });
        return out;
    }

    /** Drops a flushed marker unless a newer use arrived meanwhile. */
    public void clearLastUsed(String connectionId, long flushedMillis) {
        Object current = redis.opsForHash().get(LAST_USED, connectionId);
        if (current != null && Long.parseLong(current.toString()) <= flushedMillis) {
            redis.opsForHash().delete(LAST_USED, connectionId);
        }
    }
}
