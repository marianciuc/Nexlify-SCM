package com.marianciuc.nexifly.inventory.documents;

import java.util.List;
import java.util.UUID;

/**
 * Port of {@code documents} towards the mix-up hints: the pairs the user accepted for a stocktake, which posting turns
 * into compensated INW lines. Implemented in {@code mixup}; {@code documents} knows nothing else about it.
 */
public interface StocktakeCompensations {

    /** An accepted pair: the shortage of one product is the surplus of the other. */
    record Compensation(UUID shortageProductId, UUID surplusProductId) {
    }

    /** Accepted pairs of the stocktake, oldest decision first. */
    List<Compensation> acceptedFor(UUID stocktakeId);
}
