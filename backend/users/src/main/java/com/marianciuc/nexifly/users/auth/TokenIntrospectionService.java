package com.marianciuc.nexifly.users.auth;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.security.JwtCurrentUserConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;

/**
 * Opaque-token introspection for internal callers (vault 31 §5, RFC 7662 shape). users owns the Phantom-Token
 * sessions ({@link SessionStore}), so it answers: the opaque access token is looked up in Redis and the session's
 * Keycloak access JWT is verified with the commons {@link JwtDecoder} (JWKS signature, {@code iss}, {@code exp}); the
 * answer is built only from the verified claims (ADR-005), never from the session's identity fields. Unknown,
 * revoked or expired token, session without JWT, forged JWT → {@code {active:false}} (no reason is disclosed).
 */
@Service
public class TokenIntrospectionService {

    private static final Logger log = LoggerFactory.getLogger(TokenIntrospectionService.class);

    /**
     * Introspection answer. {@code sub} = Nexlify user id (claim {@code user_id}), {@code exp} = epoch seconds of the
     * session JWT; {@code email} is an extension used by notification for its recipient projection.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Introspection(boolean active, UUID sub, UUID companyId, List<String> roles, Long exp, String email) {

        static final Introspection INACTIVE = new Introspection(false, null, null, null, null, null);
    }

    private final SessionStore sessions;
    private final JwtDecoder jwtDecoder;

    public TokenIntrospectionService(SessionStore sessions, JwtDecoder jwtDecoder) {
        this.sessions = sessions;
        this.jwtDecoder = jwtDecoder;
    }

    public Introspection introspect(String token) {
        String value = token == null ? "" : token.trim();
        if (value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            value = value.substring(7).trim();
        }
        return session(value)
                .map(SessionData::keycloakJwt)
                .filter(jwt -> !jwt.isBlank())
                .flatMap(this::verify)
                .orElse(Introspection.INACTIVE);
    }

    private Optional<SessionData> session(String token) {
        try {
            return sessions.byAccessToken(token);
        } catch (RuntimeException e) {
            log.warn("Session lookup failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<Introspection> verify(String token) {
        try {
            Jwt jwt = jwtDecoder.decode(token);
            CurrentUser user = JwtCurrentUserConverter.toUser(jwt);
            Long exp = jwt.getExpiresAt() == null ? null : jwt.getExpiresAt().getEpochSecond();
            return Optional.of(new Introspection(true, user.userId(), user.companyId(),
                    user.roles().stream().sorted().toList(), exp, user.email()));
        } catch (JwtException | AuthenticationException e) {
            log.debug("Session JWT rejected: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
