package com.marianciuc.nexifly.inventory.documents;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;

/** Outbox facade for the warehouse-document events (vault 34 §10, note 06 §4.3) on {@code inventory-events}. */
@Component
public class StockEvents {

    public static final String GOODS_RECEIPT_POSTED = "GoodsReceiptPosted";
    public static final String STOCK_RECEIVED = "StockReceived";
    public static final String STOCK_ADJUSTED = "StockAdjusted";
    public static final String COST_ADJUSTED = "CostAdjusted";

    private final OutboxWriter outbox;
    private final String topic;

    public StockEvents(OutboxWriter outbox, InventoryProperties properties) {
        this.outbox = outbox;
        this.topic = properties.topics().events();
    }

    public void emit(String aggregateType, UUID aggregateId, String eventType, Object payload) {
        outbox.write(aggregateType, aggregateId, topic, eventType, payload);
    }

    /** As {@link #emit(String, UUID, String, Object)}, with the envelope {@code tenantId} given explicitly. */
    public void emit(String aggregateType, UUID aggregateId, String eventType, UUID tenantId, Object payload) {
        outbox.write(aggregateType, aggregateId, topic, eventType, 1, tenantId, payload);
    }
}
