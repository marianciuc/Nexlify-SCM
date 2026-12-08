package com.marianciuc.nexifly.logistic.carrier;

import java.util.Objects;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;

/**
 * The carrier a piece of work belongs to, passed as an argument from the controller (resolved once) or built from the
 * data row by a listener or job. Repositories and number sequences take it so the carrier is visible in every
 * signature (WS-6 §5.1).
 *
 * @param carrierId  company whose rows are read and written
 * @param kind       platform fleet or partner fleet
 * @param actorId    user behind the request; {@code null} for system work
 * @param actorEmail e-mail of the actor, {@code "system"} for system work
 */
public record CarrierScope(UUID carrierId, CarrierKind kind, UUID actorId, String actorEmail) {

    public static final String SYSTEM_ACTOR = "system";

    public CarrierScope {
        Objects.requireNonNull(carrierId, "carrierId");
        Objects.requireNonNull(kind, "kind");
        actorEmail = actorEmail == null ? SYSTEM_ACTOR : actorEmail;
    }

    /** Platform fleet, system actor: the 15:00 job, listeners of platform shipments. */
    public static CarrierScope platformSystem(LogisticsProperties props) {
        return new CarrierScope(props.platformCarrierId(), CarrierKind.PLATFORM, null, SYSTEM_ACTOR);
    }

    /** System scope of an arbitrary carrier (listeners and jobs that read the carrier from a data row). */
    public static CarrierScope ofCarrier(UUID carrierId, LogisticsProperties props) {
        CarrierKind kind = carrierId.equals(props.platformCarrierId()) ? CarrierKind.PLATFORM : CarrierKind.PARTNER;
        return new CarrierScope(carrierId, kind, null, SYSTEM_ACTOR);
    }

    public boolean isPlatform() {
        return kind == CarrierKind.PLATFORM;
    }

    public boolean owns(UUID rowCarrierId) {
        return carrierId.equals(rowCarrierId);
    }

    /** Platform-only operations (pickup points, other carriers' quotes, platform reports). */
    public CarrierScope requirePlatform() {
        if (!isPlatform()) {
            throw new ForbiddenException("FLEET_ACCESS_DENIED", "Operation is available to the platform carrier only");
        }
        return this;
    }
}
