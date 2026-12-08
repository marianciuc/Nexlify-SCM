package com.marianciuc.nexifly.logistic.carrier;

/**
 * {@code GET /scope}: who the caller works for. {@code companyName} is the carrier's pickup-point name (null when the
 * carrier has none yet: the frontend then uses the session's company name); money is a string ("39.00").
 */
public record ScopeView(String kind, String carrierId, String companyName, ModuleView module, long activeVehicles,
                        String pricePerVehicle) {

    public record ModuleView(boolean enabled) {
    }
}
