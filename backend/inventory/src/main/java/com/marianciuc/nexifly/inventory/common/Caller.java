package com.marianciuc.nexifly.inventory.common;

import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;

/** Shortcuts over {@link TenantContext} for the caller's company and display name. */
public final class Caller {

    private Caller() {
    }

    public static UUID companyId() {
        return TenantContext.requireCompanyId();
    }

    public static UUID userIdOrNull() {
        return TenantContext.current().map(CurrentUser::userId).orElse(null);
    }

    /** Actor label stored in histories (no user directory here: user id or SYSTEM). */
    public static String actor() {
        UUID id = userIdOrNull();
        return id == null ? "SYSTEM" : id.toString();
    }

    public static boolean hasRole(String role) {
        return TenantContext.current().map(u -> u.hasRole(role)).orElse(false);
    }
}
