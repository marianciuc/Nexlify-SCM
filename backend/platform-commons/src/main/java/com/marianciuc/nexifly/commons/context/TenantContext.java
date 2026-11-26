package com.marianciuc.nexifly.commons.context;

import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Static accessor for the {@link CurrentUser} of the current request (backed by the Spring SecurityContext). */
public final class TenantContext {

    private TenantContext() {
    }

    public static Optional<CurrentUser> current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof CurrentUser user) {
            return Optional.of(user);
        }
        return Optional.empty();
    }

    /** @throws DomainException 401 {@code AUTH_REQUIRED} when the request carries no gateway identity */
    public static CurrentUser require() {
        return current().orElseThrow(() ->
                new DomainException(ErrorCodes.AUTH_REQUIRED, HttpStatus.UNAUTHORIZED, "Authentication required"));
    }

    /** Company of the caller; 401 when absent. */
    public static UUID requireCompanyId() {
        UUID companyId = require().companyId();
        if (companyId == null) {
            throw new DomainException(ErrorCodes.AUTH_REQUIRED, HttpStatus.UNAUTHORIZED, "Tenant (JWT claim company_id) required");
        }
        return companyId;
    }

    public static Optional<UUID> companyId() {
        return current().map(CurrentUser::companyId);
    }
}
