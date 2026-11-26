package com.marianciuc.nexifly.commons.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import com.marianciuc.nexifly.commons.testapp.ContainersSupport;
import com.marianciuc.nexifly.commons.testapp.TestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;

/** With a StringRedisTemplate the auto-config prefers the Redis store (Redis 7, Testcontainers). */
@SpringBootTest(classes = TestApplication.class)
class RedisIdempotencyStoreTest extends ContainersSupport {

    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static {
        REDIS.start();
    }

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    IdempotencyStore store;

    @Test
    void autoConfiguredRedisStoreHonoursContract() {
        assertThat(store).isInstanceOf(RedisIdempotencyStore.class);
        IdempotencyStoreContract.verify(store);
    }
}
