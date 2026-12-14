package com.marianciuc.nexifly.orders.pricing;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Source of server-side offer prices (inventory). */
public interface OfferCatalog {

    /** @return offers by id; unknown ids are absent from the map */
    Map<String, OfferInfo> findOffers(Collection<String> offerIds, UUID buyerCompanyId);
}
