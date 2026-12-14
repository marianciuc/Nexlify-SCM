package com.marianciuc.nexifly.inventory.label;

import java.util.List;

/** Request bodies of {@code POST /api/v1/inventory/labels/*}. */
public final class LabelDtos {

    private LabelDtos() {
    }

    /** {@code copies} null means one. */
    public record ProductItem(String productId, Integer copies) {
    }

    /** {@code documentId} (a PZ) replaces {@code items}; {@code per} is LINE (default) or UNIT. */
    public record ProductLabels(String format, List<ProductItem> items, String documentId, String per) {
    }

    public record LocationItem(String locationId, Integer copies) {
    }

    public record LocationLabels(String format, List<LocationItem> items) {
    }

    public record BatchItem(String batchId, Integer copies) {
    }

    public record BatchLabels(String format, List<BatchItem> items) {
    }
}
