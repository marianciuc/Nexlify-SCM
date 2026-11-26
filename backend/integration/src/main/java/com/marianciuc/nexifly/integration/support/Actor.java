package com.marianciuc.nexifly.integration.support;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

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

    /** Display name for audit columns: gateway-injected e-mail when present, else the user id. */
    public static String displayName() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest request = attrs.getRequest();
            String name = request.getHeader("X-User-Name");
            if (name != null && !name.isBlank()) {
                return name.trim();
            }
            String email = request.getHeader("X-User-Email");
            if (email != null && !email.isBlank()) {
                return email.trim();
            }
        }
        UUID userId = TenantContext.current().map(CurrentUser::userId).orElse(null);
        return userId == null ? "system" : userId.toString();
    }
}
