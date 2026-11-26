package com.marianciuc.nexifly.notification.ws;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Resolves the opaque access token sent in STOMP CONNECT ({@code Authorization: Bearer opq_acc_…}) with the same
 * Redis session the gateway uses ({@code opaque:access:<token>}, legacy {@code session:acc:<token>}). Read-only.
 * Raw JWTs are not accepted here: the gateway passes them through unverified.
 */
@Component
public class OpaqueTokenResolver {

    static final String ACCESS_PREFIX = "opq_acc_";
    static final String REDIS_KEY = "opaque:access:";
    static final String REDIS_LEGACY_KEY = "session:acc:";
    private static final Logger log = LoggerFactory.getLogger(OpaqueTokenResolver.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public OpaqueTokenResolver(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public Optional<StompPrincipal> resolve(String authorizationHeader) {
        if (authorizationHeader == null) {
            return Optional.empty();
        }
        String value = authorizationHeader.trim();
        if (value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            value = value.substring(7).trim();
        }
        if (!value.startsWith(ACCESS_PREFIX)) {
            return Optional.empty();
        }
        try {
            String session = redis.opsForValue().get(REDIS_KEY + value);
            if (session == null) {
                session = redis.opsForValue().get(REDIS_LEGACY_KEY + value);
            }
            return Optional.ofNullable(session).flatMap(this::parse);
        } catch (RuntimeException e) {
            log.warn("Token lookup failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    Optional<StompPrincipal> parse(String session) {
        try {
            String s = session.trim();
            if (s.startsWith("{")) {
                JsonNode node = json.readTree(s);
                UUID userId = uuid(node.path("userId"));
                if (userId == null) {
                    return Optional.empty();
                }
                Set<String> roles = new LinkedHashSet<>();
                node.path("roles").forEach(r -> roles.add(normalizeRole(r.asString())));
                String email = node.path("email").isString() ? node.path("email").asString() : null;
                return Optional.of(new StompPrincipal(userId, uuid(node.path("companyId")), roles, email));
            }
            // legacy pipe format: userId|email|firstName|lastName|companyId|companyName|jwt
            String[] parts = s.split("\\|", 7);
            if (parts.length >= 6) {
                return Optional.of(new StompPrincipal(UUID.fromString(parts[0]), UUID.fromString(parts[4]),
                        Set.of(), parts[1]));
            }
        } catch (RuntimeException e) {
            log.warn("Malformed session data: {}", e.getMessage());
        }
        return Optional.empty();
    }

    private static UUID uuid(JsonNode n) {
        if (n == null || !n.isString()) {
            return null;
        }
        try {
            return UUID.fromString(n.asString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String normalizeRole(String role) {
        String r = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        return r.startsWith("ROLE_") ? r.substring(5) : r;
    }
}
