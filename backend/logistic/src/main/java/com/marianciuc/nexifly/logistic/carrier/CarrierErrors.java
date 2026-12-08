package com.marianciuc.nexifly.logistic.carrier;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ForbiddenException;

/** Errors of the carrier slice (built here: slice {@code common} already depends on {@code carrier}). */
public final class CarrierErrors {

    public static final String FLEET_ACCESS_DENIED = "FLEET_ACCESS_DENIED";

    private CarrierErrors() {
    }

    /** 403: the caller has no fleet of its own to act on, or the operation is the platform carrier's only. */
    public static DomainException fleetAccessDenied(String detail) {
        return new ForbiddenException(FLEET_ACCESS_DENIED, detail);
    }
}
