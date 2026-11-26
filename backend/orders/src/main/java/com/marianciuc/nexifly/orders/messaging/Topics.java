package com.marianciuc.nexifly.orders.messaging;

/** Topic names (vault note 06 §2). */
public final class Topics {
    public static final String ORDER_EVENTS = "order-events";
    public static final String INVENTORY_COMMANDS = "inventory-commands";
    public static final String BILLING_COMMANDS = "billing-commands";
    public static final String LOGISTICS_COMMANDS = "logistics-commands";
    public static final String INVENTORY_EVENTS = "inventory-events";
    public static final String BILLING_EVENTS = "billing-events";
    public static final String LOGISTICS_EVENTS = "logistics-events";
    public static final String ANALYTICS_EVENTS = "analytics-events";
    public static final String USER_EVENTS = "user-events";
    public static final String RFQ_EVENTS = "rfq-events";
    public static final String CONSUMER_GROUP = "orders-saga";

    private Topics() {
    }
}
