package com.marianciuc.nexifly.commons.idempotency;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@link IdempotencyStore} on the service's own database, table {@code idempotency_keys} in the connection's
 * default schema.
 *
 * <p>The table is created by {@link #createTableIfMissing()} lazily, on the first {@link #reserve} (i.e. on the first
 * mutating request, always after Flyway has migrated the schema), with {@code CREATE TABLE IF NOT EXISTS}. It must not
 * be created at bean initialisation: the filter registration is instantiated in {@code onRefresh()}, before
 * Flyway's initializer, and an object in an empty schema makes Flyway treat it as non-empty (baseline instead of
 * migrate). It is deliberately NOT a Flyway migration in {@code db/commons}: services have already applied their
 * own V1..Vn, so a commons {@code V0_4} would be "out of order" and fail Flyway validation everywhere. The table is a
 * pure cache (24 h rows) with no references from domain tables, so owning it outside Flyway is safe; Hibernate
 * {@code ddl-auto=validate} ignores tables without entities.
 *
 * <p>Reservation is a plain {@code INSERT} on the primary key ({@link DuplicateKeyException} = already there),
 * which is atomic across instances on any SQL database. Expired rows are removed for the key on every reserve and
 * in bulk at most every 10 minutes.
 */
public class JdbcIdempotencyStore implements IdempotencyStore {

    private static final Logger log = LoggerFactory.getLogger(JdbcIdempotencyStore.class);
    private static final long PURGE_EVERY_MS = Duration.ofMinutes(10).toMillis();

    static final String DDL = """
            CREATE TABLE IF NOT EXISTS idempotency_keys (
                scope_hash   VARCHAR(64)   NOT NULL PRIMARY KEY,
                user_id      VARCHAR(64)   NOT NULL,
                idem_key     VARCHAR(255)  NOT NULL,
                http_method  VARCHAR(10)   NOT NULL,
                path         VARCHAR(2048) NOT NULL,
                request_hash VARCHAR(64)   NOT NULL,
                status       INTEGER,
                content_type VARCHAR(255),
                location     VARCHAR(2048),
                body         BYTEA,
                created_at   TIMESTAMP WITH TIME ZONE NOT NULL,
                expires_at   TIMESTAMP WITH TIME ZONE NOT NULL
            )""";
    static final String INDEX_DDL =
            "CREATE INDEX IF NOT EXISTS idx_idempotency_keys_expires_at ON idempotency_keys (expires_at)";

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final AtomicLong lastPurge = new AtomicLong();
    private final java.util.concurrent.atomic.AtomicBoolean tableReady = new java.util.concurrent.atomic.AtomicBoolean();

    public JdbcIdempotencyStore(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Idempotent; failures (e.g. no CREATE privilege) are logged, not fatal. */
    public void createTableIfMissing() {
        try {
            jdbc.execute(DDL);
            jdbc.execute(INDEX_DDL);
            tableReady.set(true);
        } catch (DataAccessException e) {
            log.warn("Could not create table idempotency_keys; Idempotency-Key requests will fail until it exists: {}",
                    e.getMessage());
        }
    }

    @Override
    public Optional<IdempotencyRecord> reserve(IdempotencyScope scope, String requestHash, Duration lockTimeout) {
        if (!tableReady.get()) {
            createTableIfMissing();
        }
        Instant now = clock.instant();
        purgeExpired(now);
        String id = scope.id();
        for (int attempt = 0; attempt < 2; attempt++) {
            jdbc.update("DELETE FROM idempotency_keys WHERE scope_hash = ? AND expires_at <= ?", id, ts(now));
            try {
                jdbc.update("""
                        INSERT INTO idempotency_keys (scope_hash, user_id, idem_key, http_method, path, request_hash,
                                                      created_at, expires_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                        id, scope.userId(), scope.key(), scope.method(), truncate(scope.path(), 2048), requestHash,
                        ts(now), ts(now.plus(lockTimeout)));
                return Optional.empty();
            } catch (DuplicateKeyException e) {
                Optional<IdempotencyRecord> existing = find(id);
                if (existing.isPresent()) {
                    return existing;
                }
                // Row disappeared between INSERT and SELECT (released/expired): try once more.
            }
        }
        return Optional.of(new IdempotencyRecord(requestHash, null));
    }

    private Optional<IdempotencyRecord> find(String id) {
        List<IdempotencyRecord> rows = jdbc.query(
                "SELECT request_hash, status, content_type, location, body FROM idempotency_keys WHERE scope_hash = ?",
                (rs, n) -> {
                    int status = rs.getInt("status");
                    StoredResponse response = rs.wasNull() ? null : new StoredResponse(status,
                            rs.getString("content_type"), rs.getString("location"), rs.getBytes("body"));
                    return new IdempotencyRecord(rs.getString("request_hash"), response);
                }, id);
        return rows.stream().findFirst();
    }

    @Override
    public void complete(IdempotencyScope scope, String requestHash, StoredResponse response, Duration ttl) {
        Instant now = clock.instant();
        jdbc.update("""
                UPDATE idempotency_keys SET status = ?, content_type = ?, location = ?, body = ?, expires_at = ?
                WHERE scope_hash = ?""",
                response.status(), response.contentType(), response.location(), response.body(),
                ts(now.plus(ttl)), scope.id());
    }

    @Override
    public void release(IdempotencyScope scope) {
        jdbc.update("DELETE FROM idempotency_keys WHERE scope_hash = ?", scope.id());
    }

    private void purgeExpired(Instant now) {
        long last = lastPurge.get();
        if (now.toEpochMilli() - last >= PURGE_EVERY_MS && lastPurge.compareAndSet(last, now.toEpochMilli())) {
            int removed = jdbc.update("DELETE FROM idempotency_keys WHERE expires_at <= ?", ts(now));
            if (removed > 0) {
                log.debug("Purged {} expired idempotency keys", removed);
            }
        }
    }

    private static OffsetDateTime ts(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
