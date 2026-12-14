package com.marianciuc.nexifly.integration.apikey;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.json.JsonMapper;

/** The registry against a real Redis: what the gateway reads, what is revoked, what is scanned. */
@Tag("integration")
class ApiKeyRegistryRedisIT {

    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);
    static LettuceConnectionFactory factory;
    static StringRedisTemplate redis;
    static ApiKeyRegistry registry;

    @BeforeAll
    static void start() {
        REDIS.start();
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        factory.afterPropertiesSet();
        redis = new StringRedisTemplate(factory);
        redis.afterPropertiesSet();
        registry = new ApiKeyRegistry(redis, JsonMapper.builder().build());
    }

    @AfterAll
    static void stop() {
        factory.destroy();
        REDIS.stop();
    }

    static ApiKeyEntry entry(String id) {
        return new ApiKeyEntry(id, "00000000-0000-0000-0000-000000000020", "ERP", List.of("OFFERS"), List.of("SELL"),
                600, true);
    }

    @Test
    void putIsReadableAndRemoveRevokes() {
        registry.put("h1", entry("c1"), null);
        String json = redis.opsForValue().get("apikey:v1:h1");
        assertThat(json).contains("\"connectionId\":\"c1\"").contains("\"featureApi\":true").doesNotContain("h1");
        assertThat(registry.publishedHashes()).contains("h1");

        registry.remove("h1");
        registry.remove(null);
        assertThat(redis.opsForValue().get("apikey:v1:h1")).isNull();
    }

    @Test
    void ttlEntryExpires() throws Exception {
        registry.put("h2", entry("c2"), Duration.ofMillis(300));
        assertThat(redis.opsForValue().get("apikey:v1:h2")).isNotNull();
        Thread.sleep(700);
        assertThat(redis.opsForValue().get("apikey:v1:h2")).isNull();
    }

    @Test
    void nonPositiveTtlRemovesTheEntry() {
        registry.put("h3", entry("c3"), null);
        registry.put("h3", entry("c3"), Duration.ZERO);
        assertThat(redis.opsForValue().get("apikey:v1:h3")).isNull();
    }

    @Test
    void lastUsedMarkersAreReadAndClearedOnlyWhenNotNewer() {
        redis.opsForHash().put(ApiKeyRegistry.LAST_USED, "c4", "1000");
        redis.opsForHash().put(ApiKeyRegistry.LAST_USED, "c5", "not-a-number");
        assertThat(registry.lastUsed()).containsEntry("c4", 1000L).doesNotContainKey("c5");
        assertThat(redis.opsForHash().get(ApiKeyRegistry.LAST_USED, "c5")).isNull();

        redis.opsForHash().put(ApiKeyRegistry.LAST_USED, "c4", "2000"); // a newer use arrived while flushing
        registry.clearLastUsed("c4", 1000L);
        assertThat(registry.lastUsed()).containsEntry("c4", 2000L);
        registry.clearLastUsed("c4", 2000L);
        assertThat(registry.lastUsed()).doesNotContainKey("c4");
    }
}
