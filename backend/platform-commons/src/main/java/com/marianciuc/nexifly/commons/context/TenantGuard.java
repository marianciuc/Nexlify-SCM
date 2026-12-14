package com.marianciuc.nexifly.commons.context;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.NotFoundException;

/**
 * Tenant isolation checks. A resource of another company is reported as 404 {@code NOT_FOUND} (never 403), so
 * the existence of foreign ids is not leaked (IDOR, note 05 §7.1).
 */
public class TenantGuard {

    static final String NOT_FOUND_DETAIL = "Resource not found";

    /** @throws NotFoundException when the caller's company is not {@code ownerCompanyId} */
    public void requireSameTenant(UUID ownerCompanyId) {
        UUID caller = TenantContext.current().map(CurrentUser::companyId).orElse(null);
        if (caller == null || ownerCompanyId == null || !caller.equals(ownerCompanyId)) {
            throw new NotFoundException(NOT_FOUND_DETAIL);
        }
    }

    /** Unwraps a lookup result and checks ownership in one step: missing and foreign both become 404. */
    public <T> T requireOwned(Optional<T> resource, Function<T, UUID> ownerCompanyId) {
        T value = resource.orElseThrow(() -> new NotFoundException(NOT_FOUND_DETAIL));
        requireSameTenant(ownerCompanyId.apply(value));
        return value;
    }

    /** Two-sided resources (order, invoice): the caller must be the buyer or the seller. */
    public <T> T requireEitherSide(Optional<T> resource, Function<T, UUID> buyerCompanyId,
                                   Function<T, UUID> sellerCompanyId) {
        T value = resource.orElseThrow(() -> new NotFoundException(NOT_FOUND_DETAIL));
        UUID caller = TenantContext.current().map(CurrentUser::companyId).orElse(null);
        if (caller == null || !(caller.equals(buyerCompanyId.apply(value)) || caller.equals(sellerCompanyId.apply(value)))) {
            throw new NotFoundException(NOT_FOUND_DETAIL);
        }
        return value;
    }

    /** @throws ForbiddenException 403 {@code FORBIDDEN_CAPABILITY} when the company lacks the capability */
    public void requireCapability(String capability) {
        boolean has = TenantContext.current().map(u -> u.hasCapability(capability)).orElse(false);
        if (!has) {
            throw new ForbiddenException(ErrorCodes.FORBIDDEN_CAPABILITY, "Company capability required: " + capability);
        }
    }
}
