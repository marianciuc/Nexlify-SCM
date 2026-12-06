package com.marianciuc.nexifly.inventory.mixup;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Wire shape of the mix-up hints. */
public final class MixupDtos {

    private MixupDtos() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HintView(
            String id,
            String source,
            String stocktakeId,
            /** Number of the source stocktake (null for a movement hint) and when it was started / posted. */
            String stocktakeNumber,
            String stocktakeStartedAt,
            String stocktakePostedAt,
            String warehouseId,
            String warehouseCode,
            String shortageProductId,
            String shortageProductName,
            String surplusProductId,
            String surplusProductName,
            int shortageQty,
            int surplusQty,
            double score,
            String valueDiff,
            String status,
            String decidedBy,
            String decidedAt,
            String createdAt,
            /** false for a hint that was decided or whose stocktake is posted: history, no actions. */
            boolean decidable) {
    }
}
