package com.marianciuc.nexifly.integration.support;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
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

    /** Display name for audit columns: the e-mail claim of the caller's JWT when present, else the user id. */
    public static String displayName() {
        CurrentUser user = TenantContext.current().orElse(null);
        if (user == null || user.userId() == null) {
            return "system";
        }
        return user.email() != null && !user.email().isBlank() ? user.email().trim() : user.userId().toString();
    }
}
