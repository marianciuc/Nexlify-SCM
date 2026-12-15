package com.marianciuc.nexifly.billing.messaging;

import java.util.UUID;

import com.marianciuc.nexifly.billing.commission.CommissionService;
import com.marianciuc.nexifly.billing.invoice.InvoiceService;
import com.marianciuc.nexifly.billing.payment.RefundService;
import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Saga participant (group {@code billing}): {@code billing-commands} from orders, plus {@code OrderCompleted}
 * (commission accrual) and {@code ShipmentDelivered{kind=TRANSFER}} (transport invoice for a transfer). Envelope
 * v1, dispatch by {@code eventType}, exactly-once effect via {@link IdempotentConsumer}; a failing handler is
 * retried and then sent to {@code <topic>.DLT} (see {@code KafkaConfig}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BillingMessageListener {

    private final IdempotentConsumer idempotent;
    private final JsonMapper json;
    private final InvoiceService invoices;
    private final RefundService refunds;
    private final CommissionService commissions;

    @KafkaListener(topics = BillingTopics.BILLING_COMMANDS, groupId = BillingTopics.CONSUMER_GROUP,
            autoStartup = "${billing.messaging.listeners-enabled:true}")
    public void onCommand(ConsumerRecord<String, String> record) {
        handle(record.value());
    }

    @KafkaListener(topics = {BillingTopics.ORDER_EVENTS, BillingTopics.LOGISTICS_EVENTS}, groupId = BillingTopics.CONSUMER_GROUP,
            autoStartup = "${billing.messaging.listeners-enabled:true}")
    public void onDomainEvent(ConsumerRecord<String, String> record) {
        handle(record.value());
    }

    /** @return true when the message was applied (false: duplicate or not for billing) */
    public boolean handle(String value) {
        JsonNode envelope = json.readTree(value);
        String type = envelope.path("eventType").asString();
        if (!handles(type, envelope.path("payload"))) {
            return false;
        }
        UUID eventId = UUID.fromString(envelope.path("eventId").asString());
        JsonNode payload = envelope.path("payload");
        return idempotent.runOnce(eventId, BillingTopics.CONSUMER_GROUP, () -> dispatch(type, payload));
    }

    private boolean handles(String type, JsonNode payload) {
        return switch (type) {
            case BillingTopics.ISSUE_INVOICES, BillingTopics.CANCEL_INVOICES, BillingTopics.ISSUE_CREDIT_NOTE,
                 BillingTopics.REFUND_PAYMENT, BillingTopics.ORDER_COMPLETED -> true;
            // Only warehouse transfers are billed. ORDER shipments (platform or partner carried) and DIRECT ones
            // (WS-6: a partner's own sales, invoiced by the partner) change nothing here.
            case BillingTopics.SHIPMENT_DELIVERED -> "TRANSFER".equals(payload.path("kind").asString());
            default -> false;
        };
    }

    private void dispatch(String type, JsonNode p) {
        log.info("billing handles {}", type);
        Commands.RefundPayment refund = null;
        switch (type) {
            case BillingTopics.ISSUE_INVOICES -> invoices.issueForOrder(Commands.issueInvoices(p));
            case BillingTopics.CANCEL_INVOICES -> {
                Commands.CancelInvoices c = Commands.cancelInvoices(p);
                boolean invoiced = invoices.cancelForOrder(c.orderId(), c.reason());
                // Billing owns the payments. orders sends RefundPayment only for money it has seen; after a payment
                // timeout PaymentReceived may still be on its way, so everything held for the order goes back here.
                refund = invoiced ? Commands.RefundPayment.allHeld(c.orderId(), c.reason()) : null;
            }
            case BillingTopics.ISSUE_CREDIT_NOTE -> invoices.issueCreditNote(Commands.issueCreditNote(p));
            case BillingTopics.REFUND_PAYMENT -> refund = Commands.refundPayment(p);
            case BillingTopics.ORDER_COMPLETED -> {
                Commands.OrderCompleted c = Commands.orderCompleted(p);
                commissions.accrueForCompletedOrder(c.orderId(), c.orderNumber(), c.sellerCompanyId(), c.goodsNet(),
                        c.commissionNet(), c.completedAt());
            }
            case BillingTopics.SHIPMENT_DELIVERED -> invoices.invoiceTransfer(Commands.transferDelivered(p));
            default -> log.debug("ignored {}", type);
        }
        if (refund != null) {
            refunds.refundForOrder(refund);
        }
    }
}
