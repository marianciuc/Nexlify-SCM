package com.marianciuc.nexifly.inventory.pricing;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import com.marianciuc.nexifly.inventory.product.OfferEvents;
import org.springframework.stereotype.Component;

/** {@link OfferEvents} on the pricing emitter ({@link PricingSupport#publishOfferUpserted}). */
@Component
class PricingOfferEvents implements OfferEvents {

    private final OfferRepository offers;
    private final PricingSupport support;

    PricingOfferEvents(OfferRepository offers, PricingSupport support) {
        this.offers = offers;
        this.support = support;
    }

    @Override
    public void republish(UUID offerId) {
        offers.findById(offerId).filter(o -> o.getStatus() != OfferStatus.ARCHIVED)
                .ifPresent(support::publishOfferUpserted);
    }
}
