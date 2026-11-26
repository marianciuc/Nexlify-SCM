package com.marianciuc.nexifly.users.auth;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Value of {@code opaque:access:<accessToken>} in Redis. The gateway reads this exact JSON
 * ({@code Gateway/.../domain/SessionData.java}) and turns it into the X-User-* headers.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SessionData(
        String sessionId,
        UUID userId,
        String email,
        String firstName,
        String lastName,
        UUID companyId,
        String companyName,
        List<String> roles,
        List<String> companyCapabilities,
        List<String> securityScopes,
        String environment,
        String keycloakJwt,
        String device,
        Instant createdAt) {

    public SessionData {
        roles = roles == null ? List.of() : List.copyOf(roles);
        companyCapabilities = companyCapabilities == null ? List.of() : List.copyOf(companyCapabilities);
        securityScopes = securityScopes == null ? List.of() : List.copyOf(securityScopes);
    }

    public AuthUser toUser() {
        return new AuthUser(userId, email, firstName, lastName, companyId, companyName, roles, companyCapabilities,
                securityScopes);
    }
}
