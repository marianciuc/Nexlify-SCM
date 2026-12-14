package com.marianciuc.nexifly.commons.security;

import java.util.Collection;
import java.util.Optional;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Authentication of a request whose identity was proven by a Keycloak access JWT (ADR-005); the principal is a
 * {@link CurrentUser} built from the claims ({@link JwtCurrentUserConverter}). The name is kept from the former
 * gateway-header mode so that service code ({@code new GatewayAuthenticationToken(user, authorities)}, e.g. the
 * acting-company filters) compiles unchanged. The verified {@link Jwt} is kept when known, so service-to-service
 * calls can propagate the caller's bearer token.
 */
public class GatewayAuthenticationToken extends AbstractAuthenticationToken {

    private final CurrentUser user;
    private final Jwt jwt;

    public GatewayAuthenticationToken(CurrentUser user, Collection<? extends GrantedAuthority> authorities) {
        this(user, authorities, null);
    }

    public GatewayAuthenticationToken(CurrentUser user, Collection<? extends GrantedAuthority> authorities, Jwt jwt) {
        super(authorities);
        this.user = user;
        this.jwt = jwt;
        setAuthenticated(true);
    }

    /** The verified access token this authentication was built from (empty for derived authentications). */
    public Optional<Jwt> jwt() {
        return Optional.ofNullable(jwt);
    }

    @Override
    public Object getCredentials() {
        return jwt == null ? "" : jwt.getTokenValue();
    }

    @Override
    public CurrentUser getPrincipal() {
        return user;
    }

    @Override
    public String getName() {
        return user.userId().toString();
    }
}
