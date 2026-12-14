package com.marianciuc.nexifly.inventory.product;

import java.util.UUID;

/**
 * Port of the product package towards the offer side: announces the live offer of a product again after a card change
 * that the offer mirrors (SKU). Implemented in {@code pricing} on top of the existing {@code OfferUpserted} emitter, so
 * that this package does not depend on it (stock depends on product, pricing on stock).
 */
public interface OfferEvents {

    /** Publishes {@code OfferUpserted} for the offer with this id when it exists and is not ARCHIVED. */
    void republish(UUID offerId);
}
