package com.marianciuc.nexifly.notification.ws;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * Resolves the opaque access token sent in STOMP CONNECT ({@code Authorization: Bearer opq_acc_…}) through users'
 * internal introspection (vault 31 §5, {@link TokenIntrospectionClient}): users owns the Phantom-Token sessions,
 * verifies the session's Keycloak access JWT (JWKS, {@code iss}, {@code exp}) and answers with its claims only
 * (ADR-005) — notification no longer reads the session store. Raw JWTs are not accepted on CONNECT (the SPA only
 * holds opaque tokens). Unknown/revoked token, forged/expired session JWT, users unreachable → empty (CONNECT
 * rejected).
 */
@Component
public class OpaqueTokenResolver {

    static final String ACCESS_PREFIX = "opq_acc_";

    private final TokenIntrospectionClient introspection;

    public OpaqueTokenResolver(TokenIntrospectionClient introspection) {
        this.introspection = introspection;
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
        return introspection.introspect(value).map(i -> new StompPrincipal(i.sub(), i.companyId(),
                i.roles() == null ? Set.of() : Set.copyOf(i.roles()), i.email()));
    }
}
