package com.marianciuc.nexifly.inventory.plan;

import java.util.UUID;

/**
 * Pauses a seller's offers when its MARKET module is switched off. Implemented by catalog's SellerOfferService; the
 * port keeps {@code plan} free of catalog (catalog → stock → plan would otherwise close a package cycle).
 */
public interface OfferPauser {

    /** ACTIVE → PAUSED (+ OfferUpserted) for every offer of the seller; returns how many were paused. */
    int pauseAllForCompany(UUID sellerCompanyId);
}
