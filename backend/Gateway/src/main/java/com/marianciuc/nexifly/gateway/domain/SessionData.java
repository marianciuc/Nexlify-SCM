package com.marianciuc.nexifly.gateway.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.UUID;

/**
 * Value of {@code opaque:access:<opq_acc_…>} in Redis, written by the users service
 * ({@code users/.../auth/SessionData.java}, same JSON field names). The gateway needs only {@code userId} (session
 * sanity) and {@code keycloakJwt}, the Keycloak access token it forwards downstream (Phantom Token, ADR-005); the
 * identity fields are kept for logging.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SessionData(
        UUID userId,
        String email,
        UUID companyId,
        List<String> roles,
        List<String> companyCapabilities,
        String keycloakJwt
) {
    /** Exchange attribute holding the session resolved by the opaque-token filter (read by the rate limiter). */
    public static final String EXCHANGE_ATTRIBUTE = "nexlify.session";

    public SessionData {
        roles = roles == null ? List.of() : roles;
        companyCapabilities = companyCapabilities == null ? List.of() : companyCapabilities;
    }
}
