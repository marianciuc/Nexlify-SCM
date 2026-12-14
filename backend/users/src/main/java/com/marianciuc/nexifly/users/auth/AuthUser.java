package com.marianciuc.nexifly.users.auth;

import java.util.List;
import java.util.UUID;

/** {@code user} object of the login/refresh/exchange responses ({@code service/auth/auth-store.ts:User}). */
public record AuthUser(
        UUID id,
        String email,
        String firstName,
        String lastName,
        UUID companyId,
        String companyName,
        List<String> roles,
        List<String> companyCapabilities,
        List<String> securityScopes) {
}
