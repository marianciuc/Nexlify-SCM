package com.marianciuc.nexifly.logistic.courier;

/** A carrier whose parcels can be moved by hand: the Fake (stand and tests). The live carrier is never simulated. */
public interface SimulatableCarrier extends CarrierPort {

    /** Moves a confirmed parcel to the given platform status (IN_TRANSIT .. DELIVERED, RETURNED). */
    void simulate(String providerShipmentId, CourierStatus target);
}
