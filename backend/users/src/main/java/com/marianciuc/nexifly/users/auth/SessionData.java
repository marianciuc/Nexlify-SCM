package com.marianciuc.nexifly.users.auth;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Value of {@code opaque:access:<accessToken>} in Redis (Phantom Token, ADR-005). The gateway reads this JSON
 * ({@code Gateway/.../domain/SessionData.java}: {@code userId} and {@code keycloakJwt}) and forwards
 * {@code Authorization: Bearer <keycloakJwt>}; the other fields serve the users API ({@code /auth/me}, session list).
 *
 * @param keycloakJwt       Keycloak access JWT of this session (verified when stored, refreshed on rotation)
 * @param keycloakSessionId {@code sid} claim of that JWT, links a JWT-authenticated request back to this session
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
        Instant createdAt,
        String keycloakSessionId) {

    public SessionData {
        roles = roles == null ? List.of() : List.copyOf(roles);
        companyCapabilities = companyCapabilities == null ? List.of() : List.copyOf(companyCapabilities);
        securityScopes = securityScopes == null ? List.of() : List.copyOf(securityScopes);
    }

    /** Copy bound to a session and a Keycloak access token. */
    public SessionData withSession(String sessionId, Instant createdAt, String jwt, String sid) {
        return new SessionData(sessionId, userId, email, firstName, lastName, companyId, companyName, roles,
                companyCapabilities, securityScopes, environment, jwt, device, createdAt, sid);
    }

    public AuthUser toUser() {
        return new AuthUser(userId, email, firstName, lastName, companyId, companyName, roles, companyCapabilities,
                securityScopes);
    }
}
