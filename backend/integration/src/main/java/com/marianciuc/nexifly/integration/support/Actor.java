package com.marianciuc.nexifly.integration.support;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.security.NexlifyClaims;
import java.util.Optional;
import java.util.UUID;

/** Caller helpers on top of commons {@link TenantContext}. */
public final class Actor {

    private Actor() {
    }

    public static UUID companyId() {
        return TenantContext.requireCompanyId();
    }

    public static CurrentUser user() {
        return TenantContext.require();
    }

    /**
     * WS-0b: the connection whose API key authenticated this call. Present only for a pure machine caller
     * ({@code INTEGRATION_CLIENT} without {@code COMPANY_ADMIN}); its JWT {@code user_id} is the connection id.
     */
    public static Optional<UUID> apiKeyConnectionId() {
        return TenantContext.current()
                .filter(u -> u.hasRole(NexlifyClaims.INTEGRATION_CLIENT_ROLE) && !u.hasRole("COMPANY_ADMIN"))
                .map(CurrentUser::userId);
    }

    /** Display name for audit columns: the e-mail claim of the caller's JWT when present, else the user id. */
    public static String displayName() {
        CurrentUser user = TenantContext.current().orElse(null);
        if (user == null || user.userId() == null) {
            return "system";
        }
        if (apiKeyConnectionId().isPresent()) {
            return "api-key:" + user.userId();
        }
        return user.email() != null && !user.email().isBlank() ? user.email().trim() : user.userId().toString();
    }
}
