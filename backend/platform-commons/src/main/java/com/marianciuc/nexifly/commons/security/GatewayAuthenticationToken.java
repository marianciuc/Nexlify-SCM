package com.marianciuc.nexifly.commons.security;

import java.util.Collection;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;

/** Authentication built from gateway headers; the principal is a {@link CurrentUser}. */
public class GatewayAuthenticationToken extends AbstractAuthenticationToken {

    private final CurrentUser user;

    public GatewayAuthenticationToken(CurrentUser user, Collection<? extends GrantedAuthority> authorities) {
        super(authorities);
        this.user = user;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return "";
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
