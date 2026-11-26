package com.marianciuc.nexifly.billing.messaging;

/** Topics and event/command types (vault 06 §4.2, §4.4; 35 §10). */
public final class BillingTopics {

    public static final String BILLING_COMMANDS = "billing-commands";
    public static final String BILLING_EVENTS = "billing-events";
    public static final String ORDER_EVENTS = "order-events";
    public static final String LOGISTICS_EVENTS = "logistics-events";
    public static final String CONSUMER_GROUP = "billing";

    // commands (orders → billing)
    public static final String ISSUE_INVOICES = "IssueInvoices";
    public static final String CANCEL_INVOICES = "CancelInvoices";
    public static final String ISSUE_CREDIT_NOTE = "IssueCreditNote";
    public static final String REFUND_PAYMENT = "RefundPayment";

    // consumed events
    public static final String ORDER_COMPLETED = "OrderCompleted";
    public static final String SHIPMENT_DELIVERED = "ShipmentDelivered";

    // produced events
    public static final String INVOICE_ISSUED = "InvoiceIssued";
    public static final String PAYMENT_RECEIVED = "PaymentReceived";
    public static final String ORDER_PAYMENT_COMPLETED = "OrderPaymentCompleted";
    public static final String PAYMENT_FAILED = "PaymentFailed";
    public static final String INVOICE_OVERDUE = "InvoiceOverdue";
    public static final String INVOICE_CANCELLED = "InvoiceCancelled";
    public static final String CREDIT_NOTE_ISSUED = "CreditNoteIssued";
    public static final String REFUND_COMPLETED = "RefundCompleted";
    public static final String COMMISSION_ACCRUED = "CommissionAccrued";
    public static final String COMMISSION_RATE_CHANGED = "CommissionRateChanged";

    private BillingTopics() {
    }
}
