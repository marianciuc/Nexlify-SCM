package com.marianciuc.nexifly.orders.messaging;

import java.util.UUID;
import java.util.function.Consumer;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.orders.support.Topics;
import com.marianciuc.nexifly.orders.support.Json;
import com.marianciuc.nexifly.orders.directory.ProjectionHandler;
import com.marianciuc.nexifly.orders.rfq.RfqAwardService;
import com.marianciuc.nexifly.orders.saga.BlockedCompanyOrders;
import com.marianciuc.nexifly.orders.saga.OrderSagaOrchestrator;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumer group {@code orders-saga} (note 06 §7): reads the envelope, dedupes by {@code eventId} via
 * {@link IdempotentConsumer} and dispatches by {@code eventType}. Unknown types are ignored; malformed envelopes
 * throw {@link IllegalArgumentException} (not retried → DLT). Handler exceptions are retried by the
 * DefaultErrorHandler and end up in {@code <topic>.DLT}.
 */
@Component
public class SagaEventListener {

    private static final Logger log = LoggerFactory.getLogger(SagaEventListener.class);

    private final IdempotentConsumer idempotent;
    private final OrderSagaOrchestrator saga;
    private final ProjectionHandler projections;
    private final BlockedCompanyOrders blockedCompanies;
    private final RfqAwardService rfqAwards;
    private final JsonMapper mapper;

    public SagaEventListener(IdempotentConsumer idempotent, OrderSagaOrchestrator saga, ProjectionHandler projections,
                             BlockedCompanyOrders blockedCompanies, RfqAwardService rfqAwards, JsonMapper mapper) {
        this.idempotent = idempotent;
        this.saga = saga;
        this.projections = projections;
        this.blockedCompanies = blockedCompanies;
        this.rfqAwards = rfqAwards;
        this.mapper = mapper;
    }

    @KafkaListener(topics = Topics.INVENTORY_EVENTS, groupId = Topics.CONSUMER_GROUP)
    public void onInventory(ConsumerRecord<String, String> rec) {
        handle(rec.value());
    }

    @KafkaListener(topics = Topics.BILLING_EVENTS, groupId = Topics.CONSUMER_GROUP)
    public void onBilling(ConsumerRecord<String, String> rec) {
        handle(rec.value());
    }

    @KafkaListener(topics = Topics.LOGISTICS_EVENTS, groupId = Topics.CONSUMER_GROUP)
    public void onLogistics(ConsumerRecord<String, String> rec) {
        handle(rec.value());
    }

    @KafkaListener(topics = Topics.RFQ_EVENTS, groupId = Topics.CONSUMER_GROUP)
    public void onRfq(ConsumerRecord<String, String> rec) {
        handle(rec.value());
    }

    @KafkaListener(topics = {Topics.ANALYTICS_EVENTS, Topics.USER_EVENTS}, groupId = Topics.CONSUMER_GROUP)
    public void onProjections(ConsumerRecord<String, String> rec) {
        handle(rec.value());
    }

    /**
     * Entry point shared with tests: parses the envelope JSON and processes it once.
     *
     * @return true when the event ran, false for a duplicate or an ignored type
     */
    public boolean handle(String envelopeJson) {
        JsonNode env;
        try {
            env = mapper.readTree(envelopeJson);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Malformed event envelope", e);
        }
        UUID eventId = Json.uuid(env, "eventId");
        String type = Json.str(env, "eventType");
        if (eventId == null || type == null) {
            throw new IllegalArgumentException("Envelope without eventId/eventType");
        }
        JsonNode payload = env.path("payload");
        if (payload.isString()) {
            payload = mapper.readTree(payload.asString()); // tolerate double-encoded payloads
        }
        Consumer<JsonNode> handler = handlerFor(type, payload);
        if (handler == null) {
            log.debug("eventType {} ignored", type);
            return false;
        }
        JsonNode p = payload;
        return idempotent.runOnce(eventId, Topics.CONSUMER_GROUP, () -> handler.accept(p));
    }

    private Consumer<JsonNode> handlerFor(String type, JsonNode payload) {
        String kind = Json.str(payload, "kind");
        if ("TRANSFER".equals(kind) || "DIRECT".equals(kind)) {
            // Warehouse transfers (note 06 §4.7) and direct-sale deliveries (WS-6 §5.10) are not marketplace orders;
            // an absent kind is a pre-WS-6 event, i.e. ORDER.
            return null;
        }
        return switch (type) {
            case "StockReserved" -> saga::onStockReserved;
            case "StockReservationFailed" -> saga::onStockReservationFailed;
            case "StockReservationReleased" -> saga::onStockReservationReleased;
            case "StockReservationExpired" -> saga::onStockReservationExpired;
            case "InvoiceIssued" -> saga::onInvoiceIssued;
            case "PaymentReceived" -> saga::onPaymentReceived;
            case "OrderPaymentCompleted" -> saga::onOrderPaymentCompleted;
            case "PaymentFailed" -> saga::onPaymentFailed;
            case "InvoiceCancelled" -> saga::onInvoiceCancelled;
            case "RefundCompleted" -> saga::onRefundCompleted;
            case "CreditNoteIssued" -> saga::onCreditNoteIssued;
            case "ShipmentsCreated" -> saga::onShipmentsCreated;
            case "ShipmentPlanned" -> saga::onShipmentPlanned;
            case "ShipmentPickedUp" -> saga::onShipmentPickedUp;
            case "ShipmentDelivered" -> saga::onShipmentDelivered;
            case "ShipmentDeliveryFailed" -> saga::onShipmentDeliveryFailed;
            case "ShipmentCancelled" -> saga::onShipmentCancelled;
            case "RfqAwarded" -> rfqAwards::onRfqAwarded;
            case "CompanyRiskScored" -> projections::onCompanyRiskScored;
            case "CompanyRegistered" -> p -> projections.onCompanyStatus(p, null, type);
            case "CompanyVerified" -> p -> projections.onCompanyStatus(p, "VERIFIED", type);
            case "CompanyBlocked" -> p -> {
                projections.onCompanyStatus(p, "BLOCKED", type);
                blockedCompanies.cancelUnpaid(Json.uuid(p, "companyId"));
            };
            default -> null;
        };
    }
}
