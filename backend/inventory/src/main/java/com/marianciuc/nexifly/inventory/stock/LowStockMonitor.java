package com.marianciuc.nexifly.inventory.stock;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.inventory.common.LowStockCheck;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;
import com.marianciuc.nexifly.inventory.product.ProductReads;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one low-stock check: every path that lowers (or raises) the available quantity of a product in a warehouse calls
 * {@link #check} in its own transaction. Emits {@code StockLevelLow} once per crossing below the reorder point and
 * re-arms the flag when stock recovers.
 */
@Component
public class LowStockMonitor implements LowStockCheck {

    private static final String OFFER_AGGREGATE = "Offer";

    private final StockLevelSettingRepository settings;
    private final BatchRepository batches;
    private final ProductReads productReads;
    private final OutboxWriter outbox;
    private final InventoryProperties props;

    public LowStockMonitor(StockLevelSettingRepository settings, BatchRepository batches, ProductReads productReads,
                           OutboxWriter outbox, InventoryProperties props) {
        this.settings = settings;
        this.batches = batches;
        this.productReads = productReads;
        this.outbox = outbox;
        this.props = props;
    }

    /** @param pairs entries (product id, warehouse id) whose availability changed */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void check(UUID companyId, Set<Map.Entry<UUID, UUID>> pairs) {
        if (pairs.isEmpty()) {
            return;
        }
        // one query for all pairs: a query per pair would flush the persistence context each time, and a document
        // with thousands of lines (the opening-stock import) would be quadratic
        Map<Map.Entry<UUID, UUID>, StockLevelSetting> byPair = new LinkedHashMap<>();
        settings.findByOfferIdInAndWarehouseIdIn(
                        pairs.stream().map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet()),
                        pairs.stream().map(Map.Entry::getValue).collect(java.util.stream.Collectors.toSet()))
                .forEach(s -> byPair.put(Map.entry(s.getOfferId(), s.getWarehouseId()), s));
        for (var pair : pairs) {
            StockLevelSetting s = byPair.get(Map.entry(pair.getKey(), pair.getValue()));
            if (s == null) {
                continue;
            }
            if (s.getReorderPoint() <= 0) {
                if (s.isLowNotified()) { // no minimum: nothing is low, re-arm
                    s.setLowNotified(false);
                    settings.save(s);
                }
                continue;
            }
            int available = batches.findByOfferIdAndWarehouseId(pair.getKey(), pair.getValue()).stream()
                    .mapToInt(Batch::available).sum();
            if (available < s.getReorderPoint() && !s.isLowNotified()) {
                String sku = productReads.skus(Set.of(pair.getKey())).get(pair.getKey());
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("productId", pair.getKey());
                payload.put("offerId", pair.getKey());
                payload.put("sku", sku);
                payload.put("warehouseId", pair.getValue());
                payload.put("available", available);
                payload.put("reorderPoint", s.getReorderPoint());
                if (s.getMaxLevel() != null) {
                    payload.put("maxLevel", s.getMaxLevel());
                }
                if (s.getReorderQty() != null) {
                    payload.put("reorderQty", s.getReorderQty());
                }
                payload.put("sellerCompanyId", companyId);
                payload.put("notify", s.notifyRoles());
                // aggregate = the product (key offerId), not the saga's "Order" aggregate type
                outbox.write(OFFER_AGGREGATE, pair.getKey(), props.topics().events(), "StockLevelLow", 1, companyId,
                        payload);
                s.setLowNotified(true);
                settings.save(s);
            } else if (available >= s.getReorderPoint() && s.isLowNotified()) {
                s.setLowNotified(false);
                settings.save(s);
            }
        }
    }
}
