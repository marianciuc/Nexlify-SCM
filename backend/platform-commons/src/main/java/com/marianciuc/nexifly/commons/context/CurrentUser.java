package com.marianciuc.nexifly.commons.context;

import java.util.Set;
import java.util.UUID;

/**
 * Identity of the caller as asserted by the gateway (headers {@code X-User-Id}, {@code X-Tenant-Id},
 * {@code X-User-Roles}, {@code X-Company-Capabilities}). It is the principal of the Spring Security
 * {@code Authentication}.
 *
 * @param userId       Keycloak subject of the user
 * @param companyId    tenant (company) the user acts for; {@code null} only for platform/system calls
 * @param roles        role names without the {@code ROLE_} prefix, e.g. {@code PURCHASER}
 * @param capabilities company capabilities, e.g. {@code BUY}, {@code SELL}, {@code CARRY}, {@code PLATFORM}
 */
public record CurrentUser(UUID userId, UUID companyId, Set<String> roles, Set<String> capabilities) {

    public CurrentUser {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
        capabilities = capabilities == null ? Set.of() : Set.copyOf(capabilities);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean hasCapability(String capability) {
        return capabilities.contains(capability);
    }
}
