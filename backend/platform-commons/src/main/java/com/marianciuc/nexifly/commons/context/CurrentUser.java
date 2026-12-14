package com.marianciuc.nexifly.commons.context;

import java.util.Set;
import java.util.UUID;

/**
 * Identity of the caller, taken only from the claims of a verified Keycloak access JWT (ADR-005): {@code user_id},
 * {@code company_id}, {@code realm_access.roles}, {@code capabilities}, {@code email}. It is the principal of the
 * Spring Security {@code Authentication} ({@code GatewayAuthenticationToken}).
 *
 * @param userId       Nexlify user id (users DB id, claim {@code user_id})
 * @param companyId    tenant (company) the user acts for (claim {@code company_id}); {@code null} only when absent
 * @param roles        role names without the {@code ROLE_} prefix, e.g. {@code PURCHASER}
 * @param capabilities company capabilities, e.g. {@code BUY}, {@code SELL}, {@code CARRY}, {@code PLATFORM}
 * @param email        e-mail of the user (claim {@code email}); {@code null} for service accounts
 */
public record CurrentUser(UUID userId, UUID companyId, Set<String> roles, Set<String> capabilities, String email) {

    public CurrentUser {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
        capabilities = capabilities == null ? Set.of() : Set.copyOf(capabilities);
    }

    /** Identity without an e-mail (system callers, tests, acting-company copies). */
    public CurrentUser(UUID userId, UUID companyId, Set<String> roles, Set<String> capabilities) {
        this(userId, companyId, roles, capabilities, null);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean hasCapability(String capability) {
        return capabilities.contains(capability);
    }
}
