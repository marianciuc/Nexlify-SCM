package com.marianciuc.nexifly.users.auth;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.marianciuc.nexifly.users.config.UsersProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phantom-token session store in Redis (vault 31 §2). Keys:
 * <ul>
 *   <li>{@code opaque:access:<opq_acc_…>} → {@link SessionData} JSON incl. the Keycloak access JWT, TTL ≤ JWT
 *       lifetime (read by the gateway, which forwards the JWT)</li>
 *   <li>{@code opaque:refresh:<opq_ref_…>} → {@link RefreshData} JSON, TTL = refresh TTL</li>
 *   <li>{@code opaque:user:<userId>} → set of the user's refresh tokens (session list, logout-all on block)</li>
 * </ul>
 * Refresh rotates both tokens and deletes the old pair.
 */
@Component
public class SessionStore {

    public static final String ACCESS_PREFIX = "opq_acc_";
    public static final String REFRESH_PREFIX = "opq_ref_";
    public static final String ACCESS_KEY = "opaque:access:";
    public static final String REFRESH_KEY = "opaque:refresh:";
    public static final String USER_KEY = "opaque:user:";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final UsersProperties props;
    private final Clock clock;

    public SessionStore(StringRedisTemplate redis, JsonMapper json, UsersProperties props, Clock clock) {
        this.redis = redis;
        this.json = json;
        this.props = props;
        this.clock = clock;
    }

    /** Refresh-token record; also the session list entry. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RefreshData(String sessionId, UUID userId, String accessToken, String device, Instant createdAt,
                              String keycloakRefreshToken, String keycloakSessionId) {
    }

    public record Issued(String accessToken, String refreshToken, SessionData session) {
    }

    /**
     * Stores a new opaque pair.
     *
     * @param identity             session identity incl. the Keycloak access JWT and its {@code sid}
     * @param accessTtl            opaque access lifetime; never longer than the JWT (the gateway forwards the JWT)
     * @param keycloakRefreshToken Keycloak refresh token used for the next rotation
     */
    public Issued issue(SessionData identity, String sessionId, Instant createdAt, String keycloakRefreshToken,
                        Duration accessTtl) {
        String access = token(ACCESS_PREFIX);
        String refresh = token(REFRESH_PREFIX);
        String sid = sessionId != null ? sessionId : UUID.randomUUID().toString();
        Instant created = createdAt != null ? createdAt : clock.instant();
        SessionData session = identity.withSession(sid, created, identity.keycloakJwt(), identity.keycloakSessionId());
        redis.opsForValue().set(ACCESS_KEY + access, json.writeValueAsString(session), accessTtl);
        RefreshData rd = new RefreshData(sid, identity.userId(), access, identity.device(), created, keycloakRefreshToken,
                identity.keycloakSessionId());
        redis.opsForValue().set(REFRESH_KEY + refresh, json.writeValueAsString(rd), props.refreshTtl());
        String userKey = USER_KEY + identity.userId();
        redis.opsForSet().add(userKey, refresh);
        redis.expire(userKey, props.refreshTtl());
        return new Issued(access, refresh, session);
    }

    public Optional<SessionData> byAccessToken(String accessToken) {
        if (accessToken == null || !accessToken.startsWith(ACCESS_PREFIX)) {
            return Optional.empty();
        }
        String raw = redis.opsForValue().get(ACCESS_KEY + accessToken);
        return raw == null ? Optional.empty() : Optional.of(json.readValue(raw, SessionData.class));
    }

    /** Atomically consumes a refresh token (GETDEL) so a replayed token cannot be rotated twice. */
    public Optional<RefreshData> consumeRefresh(String refreshToken) {
        Optional<RefreshData> rd = takeRefresh(refreshToken);
        rd.ifPresent(r -> dropAccess(r.accessToken()));
        return rd;
    }

    /**
     * Like {@link #consumeRefresh} but the old opaque access token stays valid (until its TTL): the caller drops it
     * with {@link #dropAccess} once the new pair is issued, or puts the refresh token back with
     * {@link #restoreRefresh} when the rotation failed transiently, so the session survives.
     */
    public Optional<RefreshData> takeRefresh(String refreshToken) {
        if (refreshToken == null || !refreshToken.startsWith(REFRESH_PREFIX)) {
            return Optional.empty();
        }
        String raw = redis.opsForValue().getAndDelete(REFRESH_KEY + refreshToken);
        if (raw == null) {
            return Optional.empty();
        }
        RefreshData rd = json.readValue(raw, RefreshData.class);
        redis.opsForSet().remove(USER_KEY + rd.userId(), refreshToken);
        return Optional.of(rd);
    }

    public void dropAccess(String accessToken) {
        if (accessToken != null) {
            redis.delete(ACCESS_KEY + accessToken);
        }
    }

    /** Puts a taken refresh token back (same opaque value, full refresh TTL) — rotation failed, session kept. */
    public void restoreRefresh(String refreshToken, RefreshData rd) {
        redis.opsForValue().set(REFRESH_KEY + refreshToken, json.writeValueAsString(rd), props.refreshTtl());
        String userKey = USER_KEY + rd.userId();
        redis.opsForSet().add(userKey, refreshToken);
        redis.expire(userKey, props.refreshTtl());
    }

    /**
     * Logout of the session of {@code userId} whose Keycloak session is {@code keycloakSessionId} (the request was
     * authenticated with that session's JWT, forwarded by the gateway).
     *
     * @return the Keycloak refresh token, so the caller can end the Keycloak session too
     */
    public Optional<String> revokeByKeycloakSession(UUID userId, String keycloakSessionId) {
        if (userId == null || keycloakSessionId == null) {
            return Optional.empty();
        }
        String keycloakRefresh = null;
        for (String refresh : members(userId)) {
            String raw = redis.opsForValue().get(REFRESH_KEY + refresh);
            if (raw == null) {
                continue;
            }
            RefreshData rd = json.readValue(raw, RefreshData.class);
            if (keycloakSessionId.equals(rd.keycloakSessionId())) {
                keycloakRefresh = rd.keycloakRefreshToken();
                redis.delete(ACCESS_KEY + rd.accessToken());
                redis.delete(REFRESH_KEY + refresh);
                redis.opsForSet().remove(USER_KEY + userId, refresh);
            }
        }
        return Optional.ofNullable(keycloakRefresh);
    }

    /** Revokes every session of a user (deactivation, company block). */
    public void revokeAll(UUID userId) {
        for (String refresh : members(userId)) {
            String raw = redis.opsForValue().getAndDelete(REFRESH_KEY + refresh);
            if (raw != null) {
                redis.delete(ACCESS_KEY + json.readValue(raw, RefreshData.class).accessToken());
            }
        }
        redis.delete(USER_KEY + userId);
    }

    /** Live sessions of a user; stale set members are pruned. */
    public List<RefreshData> sessions(UUID userId) {
        List<RefreshData> result = new ArrayList<>();
        for (String refresh : members(userId)) {
            String raw = redis.opsForValue().get(REFRESH_KEY + refresh);
            if (raw == null) {
                redis.opsForSet().remove(USER_KEY + userId, refresh);
            } else {
                result.add(json.readValue(raw, RefreshData.class));
            }
        }
        return result;
    }

    private Set<String> members(UUID userId) {
        Set<String> m = redis.opsForSet().members(USER_KEY + userId);
        return m == null ? Set.of() : m;
    }

    private static String token(String prefix) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
