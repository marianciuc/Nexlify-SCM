package com.marianciuc.nexifly.commons.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

import javax.sql.DataSource;

import com.marianciuc.nexifly.commons.testapp.ContainersSupport;
import com.marianciuc.nexifly.commons.testapp.TestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** JDBC store on Postgres 16; without Redis the auto-config picks it and creates the table at startup. */
@SpringBootTest(classes = TestApplication.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration")
class JdbcIdempotencyStoreTest extends ContainersSupport {

    @Autowired
    IdempotencyStore autoConfigured;
    @Autowired
    DataSource dataSource;

    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void autoConfiguredStoreIsJdbcAndCreatesTableInServiceSchemaOnFirstUse() {
        assertThat(autoConfigured).isInstanceOf(JdbcIdempotencyStore.class);
        // lazily on first use (after Flyway), never at bean initialisation
        autoConfigured.reserve(new IdempotencyScope(UUID.randomUUID().toString(), "POST", "/first", "k"), "h",
                Duration.ofMinutes(1));
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'test_svc' AND table_name = 'idempotency_keys'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void contract() {
        JdbcIdempotencyStore store = new JdbcIdempotencyStore(new JdbcTemplate(dataSource), Clock.systemUTC());
        store.createTableIfMissing(); // idempotent
        IdempotencyStoreContract.verify(store);
    }

    @Test
    void expiredEntriesAreReclaimed() {
        MutableClock clock = new MutableClock();
        JdbcIdempotencyStore store = new JdbcIdempotencyStore(new JdbcTemplate(dataSource), clock);
        IdempotencyScope scope = new IdempotencyScope(UUID.randomUUID().toString(), "POST", "/x", "k");

        assertThat(store.reserve(scope, "h", Duration.ofMinutes(5))).isEmpty();
        clock.now = clock.now.plus(Duration.ofMinutes(6));
        assertThat(store.reserve(scope, "h", Duration.ofMinutes(5))).as("stale in-flight lock").isEmpty();

        store.complete(scope, "h", new StoredResponse(200, null, null, new byte[0]), Duration.ofHours(24));
        clock.now = clock.now.plus(Duration.ofHours(23));
        assertThat(store.reserve(scope, "h", Duration.ofMinutes(5))).isPresent();
        clock.now = clock.now.plus(Duration.ofHours(2));
        assertThat(store.reserve(scope, "h", Duration.ofMinutes(5))).as("after 24 h").isEmpty();
    }
}
