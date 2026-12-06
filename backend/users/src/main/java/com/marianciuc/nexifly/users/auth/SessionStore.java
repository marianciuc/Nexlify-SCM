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
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phantom-token session store in Redis (vault 31 §2). Keys:
 * <ul>
 *   <li>{@code opaque:access:<opq_acc_…>} → {@link SessionData} JSON incl. the Keycloak access JWT, TTL ≤ JWT
 *       lifetime (read by the gateway, which forwards the JWT)</li>
 *   <li>{@code opaque:refresh:<opq_ref_…>} → {@link RefreshData} JSON, TTL = refresh TTL</li>
 *   <li>{@code opaque:user:<userId>} → set of the user's refresh tokens (session list, logout-all on block)</li>
 *   <li>{@code opaque:inflight:<userId>} → opaque access tokens of refreshes in flight (their refresh token is taken,
 *       so the revoke paths find the access token here)</li>
 *   <li>{@code opaque:epoch:<userId>} / {@code opaque:epoch:<userId>:<keycloakSid>} → revocation epochs, bumped by
 *       {@link #revokeAll} / {@link #revokeByKeycloakSession} BEFORE they delete anything</li>
 * </ul>
 * Refresh rotates both tokens and deletes the old pair. A refresh captures the epochs when it takes the refresh token;
 * putting the token back ({@link #restoreRefresh}) or keeping a newly issued pair ({@link #unchangedSince}) is only
 * allowed while they have not moved, so a revocation that ran while the refresh was in flight always wins.
 */
@Component
public class SessionStore {

    public static final String ACCESS_PREFIX = "opq_acc_";
    public static final String REFRESH_PREFIX = "opq_ref_";
    public static final String ACCESS_KEY = "opaque:access:";
    public static final String REFRESH_KEY = "opaque:refresh:";
    public static final String USER_KEY = "opaque:user:";
    public static final String INFLIGHT_KEY = "opaque:inflight:";
    public static final String EPOCH_KEY = "opaque:epoch:";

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
        Optional<Taken> taken = takeRefresh(refreshToken);
        taken.ifPresent(this::release);
        return taken.map(Taken::data);
    }

    /**
     * A refresh token taken by an in-flight refresh: its data, the revocation epochs seen at that moment and the
     * instant the token would have expired (a restore never extends its life).
     */
    public record Taken(String refreshToken, RefreshData data, String userEpoch, String sessionEpoch,
                        Instant expiresAt) {
    }

    /**
     * Atomically (one Lua script) takes the refresh token (GET + DEL, so it is single-use), removes it from the
     * session list, records the old access token as in flight (so {@link #revokeAll} can still reach it) and
     * captures the revocation epochs and the remaining lifetime. The old opaque access token stays valid: the caller
     * ends the refresh with {@link #release} (pair rotated or refused) or {@link #restoreRefresh} (transient failure).
     */
    public Optional<Taken> takeRefresh(String refreshToken) {
        if (refreshToken == null || !refreshToken.startsWith(REFRESH_PREFIX)) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        List<?> r = redis.execute(TAKE, List.of(REFRESH_KEY + refreshToken), refreshToken, USER_KEY, INFLIGHT_KEY,
                EPOCH_KEY, String.valueOf(props.refreshTtl().toMillis()));
        if (r == null || r.isEmpty()) {
            return Optional.empty();
        }
        RefreshData rd = json.readValue((String) r.get(0), RefreshData.class);
        long pttl = Long.parseLong(String.valueOf(r.get(1)));
        Instant expiresAt = pttl < 0 ? now.plus(props.refreshTtl()) : now.plusMillis(pttl);
        return Optional.of(new Taken(refreshToken, rd, String.valueOf(r.get(2)), String.valueOf(r.get(3)), expiresAt));
    }

    public void dropAccess(String accessToken) {
        if (accessToken != null) {
            redis.delete(ACCESS_KEY + accessToken);
        }
    }

    /** Ends an in-flight refresh without putting the token back: the old access token is dropped. */
    public void release(Taken taken) {
        dropAccess(taken.data().accessToken());
        redis.opsForSet().remove(INFLIGHT_KEY + taken.data().userId(), taken.data().accessToken());
    }

    /**
     * Puts a taken refresh token back (same opaque value, with {@code data}, e.g. the newest Keycloak refresh token)
     * after a transient rotation failure, atomically and only if no revocation ran since {@link #takeRefresh} (both
     * epochs unchanged), the token was not re-created meanwhile and it has lifetime left (TTL = the original remaining
     * lifetime, never extended). Otherwise nothing is restored and the old access token is dropped.
     *
     * @return {@code true} when the session was put back
     */
    public boolean restoreRefresh(Taken taken, RefreshData data) {
        long ttlMs = Duration.between(clock.instant(), taken.expiresAt()).toMillis();
        RefreshData rd = taken.data();
        Long ok = redis.execute(RESTORE,
                List.of(REFRESH_KEY + taken.refreshToken(), EPOCH_KEY + rd.userId(), sessionEpochKey(rd),
                        USER_KEY + rd.userId(), INFLIGHT_KEY + rd.userId(), ACCESS_KEY + rd.accessToken()),
                taken.userEpoch(), taken.sessionEpoch(), json.writeValueAsString(data), String.valueOf(ttlMs),
                taken.refreshToken(), rd.accessToken());
        return ok != null && ok == 1L;
    }

    /**
     * {@code true} while no revocation of the user or of the taken session ran since {@link #takeRefresh}. Checked
     * AFTER a new pair was issued: a revocation that bumped the epoch before this check is seen here (the caller
     * {@link #discard}s the new pair); one that bumps it later lists the user's sessions afterwards and finds the new
     * pair itself.
     */
    public boolean unchangedSince(Taken taken) {
        RefreshData rd = taken.data();
        return taken.userEpoch().equals(epoch(EPOCH_KEY + rd.userId()))
                && taken.sessionEpoch().equals(epoch(sessionEpochKey(rd)));
    }

    /** Deletes a just-issued pair (a revocation raced the refresh). */
    public void discard(Issued issued, UUID userId) {
        redis.delete(ACCESS_KEY + issued.accessToken());
        redis.delete(REFRESH_KEY + issued.refreshToken());
        redis.opsForSet().remove(USER_KEY + userId, issued.refreshToken());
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
        bumpEpoch(EPOCH_KEY + userId + ":" + keycloakSessionId); // first: in-flight refreshes of it can't restore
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
        for (String access : inflight(userId)) {
            Optional<SessionData> session = byAccessToken(access);
            if (session.isEmpty() || keycloakSessionId.equals(session.get().keycloakSessionId())) {
                redis.delete(ACCESS_KEY + access);
                redis.opsForSet().remove(INFLIGHT_KEY + userId, access);
            }
        }
        return Optional.ofNullable(keycloakRefresh);
    }

    /** Revokes every session of a user (deactivation, company block). */
    public void revokeAll(UUID userId) {
        bumpEpoch(EPOCH_KEY + userId); // first: in-flight refreshes can neither restore nor keep a new pair
        for (String refresh : members(userId)) {
            String raw = redis.opsForValue().getAndDelete(REFRESH_KEY + refresh);
            if (raw != null) {
                redis.delete(ACCESS_KEY + json.readValue(raw, RefreshData.class).accessToken());
            }
        }
        redis.delete(USER_KEY + userId);
        for (String access : inflight(userId)) {
            redis.delete(ACCESS_KEY + access);
        }
        redis.delete(INFLIGHT_KEY + userId);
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

    private Set<String> inflight(UUID userId) {
        Set<String> m = redis.opsForSet().members(INFLIGHT_KEY + userId);
        return m == null ? Set.of() : m;
    }

    private void bumpEpoch(String key) {
        redis.opsForValue().increment(key);
        // outlives any refresh in flight; an expired epoch reads "0" and can only make a restore fail
        redis.expire(key, props.refreshTtl().multipliedBy(2));
    }

    private String epoch(String key) {
        String v = redis.opsForValue().get(key);
        return v == null ? "0" : v;
    }

    private static String sessionEpochKey(RefreshData rd) {
        return EPOCH_KEY + rd.userId() + ":" + (rd.keycloakSessionId() == null ? "-" : rd.keycloakSessionId());
    }

    /**
     * KEYS[1] refresh key; ARGV: token, user/inflight/epoch key prefixes, refresh TTL ms. Returns
     * {json, pttl, userEpoch, sessionEpoch} or an empty list.
     */
    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> TAKE = new DefaultRedisScript<>("""
            local raw = redis.call('GET', KEYS[1])
            if not raw then return {} end
            local pttl = redis.call('PTTL', KEYS[1])
            redis.call('DEL', KEYS[1])
            local d = cjson.decode(raw)
            local uid = tostring(d['userId'])
            local sid = d['keycloakSessionId']
            if sid == nil or sid == cjson.null then sid = '-' end
            redis.call('SREM', ARGV[2] .. uid, ARGV[1])
            if d['accessToken'] ~= nil and d['accessToken'] ~= cjson.null then
              redis.call('SADD', ARGV[3] .. uid, d['accessToken'])
              redis.call('PEXPIRE', ARGV[3] .. uid, ARGV[5])
            end
            local ue = redis.call('GET', ARGV[4] .. uid) or '0'
            local se = redis.call('GET', ARGV[4] .. uid .. ':' .. sid) or '0'
            return {raw, tostring(pttl), ue, se}
            """, List.class);

    /**
     * KEYS: refresh, user epoch, session epoch, user set, inflight set, old access key. ARGV: captured user epoch,
     * captured session epoch, refresh JSON, TTL ms, token, access token. 1 = restored, 0 = refused (access dropped).
     */
    private static final DefaultRedisScript<Long> RESTORE = new DefaultRedisScript<>("""
            redis.call('SREM', KEYS[5], ARGV[6])
            local ue = redis.call('GET', KEYS[2]) or '0'
            local se = redis.call('GET', KEYS[3]) or '0'
            local ttl = tonumber(ARGV[4])
            if ue ~= ARGV[1] or se ~= ARGV[2] or ttl <= 0 or redis.call('EXISTS', KEYS[1]) == 1 then
              redis.call('DEL', KEYS[6])
              return 0
            end
            redis.call('SET', KEYS[1], ARGV[3], 'PX', ttl)
            redis.call('SADD', KEYS[4], ARGV[5])
            if redis.call('PTTL', KEYS[4]) < ttl then redis.call('PEXPIRE', KEYS[4], ttl) end
            return 1
            """, Long.class);
}
