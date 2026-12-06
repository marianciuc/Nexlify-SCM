package com.marianciuc.nexifly.inventory.common;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Port of the low-stock check ({@code stock.LowStockMonitor}) for callers whose package must not depend on
 * {@code stock} classes beyond what the frozen ArchUnit cycle texts already record.
 */
public interface LowStockCheck {

    /** @param pairs entries (product id, warehouse id) whose availability changed; runs in the caller's transaction */
    void check(UUID companyId, Set<Map.Entry<UUID, UUID>> pairs);
}
