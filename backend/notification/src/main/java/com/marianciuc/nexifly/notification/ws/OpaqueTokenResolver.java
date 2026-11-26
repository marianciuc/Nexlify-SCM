package com.marianciuc.nexifly.notification.ws;

import java.util.Optional;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.security.JwtCurrentUserConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Resolves the opaque access token sent in STOMP CONNECT ({@code Authorization: Bearer opq_acc_…}) with the same
 * Redis session the gateway uses ({@code opaque:access:<token>}, written by users). The principal is built from the
 * session's Keycloak access JWT ({@code keycloakJwt}) after it has been verified by the commons {@link JwtDecoder}
 * (signature via JWKS, {@code iss}, {@code exp}) and converted by {@link JwtCurrentUserConverter} — never from the
 * session's identity fields (ADR-005). Raw JWTs are not accepted on CONNECT (the SPA only holds opaque tokens).
 * Read-only; unknown token, session without JWT, forged/expired JWT → empty (CONNECT rejected).
 */
@Component
public class OpaqueTokenResolver {

    static final String ACCESS_PREFIX = "opq_acc_";
    static final String REDIS_KEY = "opaque:access:";
    static final String JWT_FIELD = "keycloakJwt";
    private static final Logger log = LoggerFactory.getLogger(OpaqueTokenResolver.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final JwtDecoder jwtDecoder;

    public OpaqueTokenResolver(StringRedisTemplate redis, JsonMapper json, JwtDecoder jwtDecoder) {
        this.redis = redis;
        this.json = json;
        this.jwtDecoder = jwtDecoder;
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
        String session;
        try {
            session = redis.opsForValue().get(REDIS_KEY + value);
        } catch (RuntimeException e) {
            log.warn("Token lookup failed: {}", e.getMessage());
            return Optional.empty();
        }
        return Optional.ofNullable(session).flatMap(this::sessionJwt).flatMap(this::authenticate);
    }

    private Optional<String> sessionJwt(String session) {
        try {
            JsonNode node = json.readTree(session.trim());
            JsonNode jwt = node.path(JWT_FIELD);
            return jwt.isString() && !jwt.asString().isBlank() ? Optional.of(jwt.asString()) : Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Malformed session data: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<StompPrincipal> authenticate(String token) {
        try {
            Jwt jwt = jwtDecoder.decode(token);
            CurrentUser user = JwtCurrentUserConverter.toUser(jwt);
            return Optional.of(new StompPrincipal(user.userId(), user.companyId(), user.roles(), user.email()));
        } catch (JwtException | AuthenticationException e) {
            log.debug("Session JWT rejected: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
