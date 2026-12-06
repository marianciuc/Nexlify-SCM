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
            String warehouseId,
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
