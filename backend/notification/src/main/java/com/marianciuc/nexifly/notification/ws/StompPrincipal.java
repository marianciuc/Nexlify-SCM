package com.marianciuc.nexifly.notification.ws;

import java.security.Principal;
import java.util.Set;
import java.util.UUID;

/** Authenticated STOMP session user; {@link #getName()} is the user id used by user destinations. */
public record StompPrincipal(UUID userId, UUID companyId, Set<String> roles, String email) implements Principal {

    public StompPrincipal {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    @Override
    public String getName() {
        return userId.toString();
    }
}
