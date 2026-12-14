package com.marianciuc.nexifly.notification.kafka;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.notification.routing.DomainEvent;
import com.marianciuc.nexifly.notification.routing.NotificationIntent;
import com.marianciuc.nexifly.notification.routing.NotificationRouter;
import com.marianciuc.nexifly.notification.service.NotificationDispatcher;
import com.marianciuc.nexifly.notification.service.RecipientService;
import com.marianciuc.nexifly.notification.service.ShipmentPartiesService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Consumer group {@code notification}: domain events → in-app rows + e-mail queue; user events → recipient projection.
 * Topics added later (edition 2: {@code rfq-events}, {@code user-events} routing, {@code integration-events},
 * {@code inventory-events}, {@code analytics-events}) are read in groups of their own that start at the end of the
 * topic ({@code auto.offset.reset=latest}): subscribing an existing group with {@code earliest} would replay the
 * history as fresh notifications. Exactly-once effect per event via commons {@link IdempotentConsumer}
 * ({@code processed_events}, consumer {@value #CONSUMER}). The live push runs per pod in {@code LiveFanoutConsumer}.
 */
@Component
public class DomainEventsConsumer {

    static final String CONSUMER = "notification";
    static final String CONSUMER_RECIPIENTS = "notification-recipients";
    private static final Logger log = LoggerFactory.getLogger(DomainEventsConsumer.class);

    private final EnvelopeParser parser;
    private final NotificationRouter router;
    private final NotificationDispatcher dispatcher;
    private final RecipientService recipients;
    private final IdempotentConsumer idempotent;
    private final ShipmentPartiesService shipmentParties;

    public DomainEventsConsumer(EnvelopeParser parser, NotificationRouter router, NotificationDispatcher dispatcher,
                                RecipientService recipients, IdempotentConsumer idempotent,
                                ShipmentPartiesService shipmentParties) {
        this.parser = parser;
        this.router = router;
        this.dispatcher = dispatcher;
        this.recipients = recipients;
        this.idempotent = idempotent;
        this.shipmentParties = shipmentParties;
    }

    @KafkaListener(topics = {"order-events", "billing-events", "logistics-events"}, groupId = "notification")
    public void onDomainEvent(ConsumerRecord<String, String> record) {
        handle(record);
    }

    /**
     * {@code rfq-events} in a group of its own that starts at the end of the topic: subscribing the existing group
     * with {@code earliest} would replay every historic tender close/cancel as fresh notifications.
     */
    @KafkaListener(id = "notification-rfq", topics = "rfq-events", groupId = "notification-rfq",
            properties = {"auto.offset.reset=latest"})
    public void onRfqEvent(ConsumerRecord<String, String> record) {
        handle(record);
    }

    /**
     * {@code user-events} routing (CompanyVerified/Blocked, KYB): separate from the recipient projection below, which
     * stays in the {@code notification} group and must read the whole history.
     */
    @KafkaListener(id = "notification-users", topics = "user-events", groupId = "notification-users",
            properties = {"auto.offset.reset=latest"})
    public void onUserAlert(ConsumerRecord<String, String> record) {
        handle(record);
    }

    /** ImportJobCompleted/Failed, OutboundDeliveryFailed (RegistryCheckCompleted is for users only). */
    @KafkaListener(id = "notification-integration", topics = "integration-events", groupId = "notification-integration",
            properties = {"auto.offset.reset=latest"})
    public void onIntegrationEvent(ConsumerRecord<String, String> record) {
        handle(record);
    }

    /** StockLevelLow, stock documents, rebalance proposals, catalog moderation. */
    @KafkaListener(id = "notification-inventory", topics = "inventory-events", groupId = "notification-inventory",
            properties = {"auto.offset.reset=latest"})
    public void onInventoryEvent(ConsumerRecord<String, String> record) {
        handle(record);
    }

    /** SellerReliabilityScored (badge LOW / EXCLUDED). */
    @KafkaListener(id = "notification-analytics", topics = "analytics-events", groupId = "notification-analytics",
            properties = {"auto.offset.reset=latest"})
    public void onAnalyticsEvent(ConsumerRecord<String, String> record) {
        handle(record);
    }

    void handle(ConsumerRecord<String, String> record) {
        DomainEvent event;
        try {
            event = parser.parse(record);
        } catch (JacksonException e) {
            log.warn("Skipping unreadable message on {}@{}: {}", record.topic(), record.offset(), e.getMessage());
            return;
        }
        if ("logistics-events".equals(event.topic()) && "ShipmentPlanned".equals(event.eventType())) {
            shipmentParties.record(event); // idempotent upsert, before routing (TransportDocumentIssued needs it)
        }
        boolean companyStatus = "user-events".equals(event.topic())
                && ("CompanyVerified".equals(event.eventType()) || "CompanyBlocked".equals(event.eventType()));
        List<NotificationIntent> intents = router.route(event);
        if (intents.isEmpty()) {
            log.debug("No notification for {} {}", event.topic(), event.eventType());
            return;
        }
        boolean ran = idempotent.runOnce(event.eventId(), CONSUMER, () -> {
            if (companyStatus) {
                dispatcher.cancelReverificationReminders(event.firstUuid("companyId"));
            }
            var deliveries = dispatcher.dispatch(event.eventId(), intents);
            log.info("{} {} → {} recipient(s)", event.eventType(), event.eventId(), deliveries.size());
        });
        if (!ran) {
            log.debug("Duplicate event {} ignored", event.eventId());
        }
    }

    /** {@code UserInvited}, {@code UserRolesChanged} {userId, companyId, email, roles[], active} (note 06 §4.7). */
    @KafkaListener(topics = "user-events", groupId = "notification")
    public void onUserEvent(ConsumerRecord<String, String> record) {
        DomainEvent event;
        try {
            event = parser.parse(record);
        } catch (JacksonException e) {
            log.warn("Skipping unreadable user event @{}: {}", record.offset(), e.getMessage());
            return;
        }
        UUID userId = event.uuid("userId");
        if (userId == null || event.eventType() == null || !event.eventType().startsWith("User")) {
            return;
        }
        UUID companyId = event.firstUuid("companyId");
        List<String> roles = new ArrayList<>();
        JsonNode r = event.payload().get("roles");
        if (r != null && r.isArray()) {
            r.forEach(n -> roles.add(n.asString()));
        }
        String active = event.text("active");
        boolean isActive = !"false".equalsIgnoreCase(active) && !"UserDeactivated".equals(event.eventType());
        idempotent.runOnce(event.eventId(), CONSUMER_RECIPIENTS,
                () -> recipients.upsertFromEvent(userId, companyId, roles, event.text("email"), isActive));
    }
}
