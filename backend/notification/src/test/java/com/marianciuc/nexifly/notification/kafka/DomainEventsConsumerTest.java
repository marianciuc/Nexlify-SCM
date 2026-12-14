package com.marianciuc.nexifly.notification.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.notification.config.NotificationProperties;
import com.marianciuc.nexifly.notification.routing.NotificationIntent;
import com.marianciuc.nexifly.notification.routing.NotificationRouter;
import com.marianciuc.nexifly.notification.service.NotificationDispatcher;
import com.marianciuc.nexifly.notification.service.RecipientService;
import com.marianciuc.nexifly.notification.service.ShipmentPartiesService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.annotation.KafkaListener;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared-group consumer: edition-2 topics in groups of their own starting at {@code latest}, idempotency through
 * {@code processed_events}, the shipment projection and the KYB reminder cancellation.
 */
class DomainEventsConsumerTest {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");

    final NotificationDispatcher dispatcher = mock(NotificationDispatcher.class);
    final RecipientService recipients = mock(RecipientService.class);
    final ShipmentPartiesService shipments = mock(ShipmentPartiesService.class);
    final IdempotentConsumer idempotent = mock(IdempotentConsumer.class);
    final Set<UUID> processed = new HashSet<>();
    DomainEventsConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new DomainEventsConsumer(new EnvelopeParser(JsonMapper.builder().build()),
                new NotificationRouter(new NotificationProperties(null, null, true, null, PLATFORM)), dispatcher,
                recipients, idempotent, shipments);
        when(idempotent.runOnce(any(), eq(DomainEventsConsumer.CONSUMER), any())).thenAnswer(inv -> {
            if (!processed.add(inv.getArgument(0))) {
                return false;
            }
            ((Runnable) inv.getArgument(2)).run();
            return true;
        });
    }

    private static ConsumerRecord<String, String> record(String topic, UUID eventId, String type, String payload) {
        return new ConsumerRecord<>(topic, 0, 7L, "k", """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"tenantId":"%s","payload":%s}"""
                .formatted(eventId, type, SELLER, payload));
    }

    @Test
    void edition2TopicsAreReadInOwnGroupsFromTheEndOfTheTopic() {
        Map<String, KafkaListener> listeners = Arrays.stream(DomainEventsConsumer.class.getMethods())
                .filter(m -> m.isAnnotationPresent(KafkaListener.class))
                .collect(Collectors.toMap(Method::getName, m -> m.getAnnotation(KafkaListener.class)));
        Map<String, String> groupByTopic = Map.of("rfq-events", "notification-rfq", "integration-events",
                "notification-integration", "inventory-events", "notification-inventory", "analytics-events",
                "notification-analytics");
        groupByTopic.forEach((topic, group) -> assertThat(listeners.values()).anySatisfy(l -> {
            assertThat(l.topics()).containsExactly(topic);
            assertThat(l.groupId()).isEqualTo(group);
            assertThat(l.properties()).containsExactly("auto.offset.reset=latest");
        }));
        assertThat(listeners.get("onUserAlert").groupId()).isEqualTo("notification-users");
        assertThat(listeners.get("onUserAlert").properties()).containsExactly("auto.offset.reset=latest");
        assertThat(listeners.get("onUserEvent").groupId()).as("projection keeps the whole history")
                .isEqualTo("notification");
        assertThat(listeners.get("onDomainEvent").topics())
                .containsExactlyInAnyOrder("order-events", "billing-events", "logistics-events");
    }

    @Test
    @SuppressWarnings("unchecked")
    void routedEventIsDispatchedOnceAndRedeliveryIsADuplicate() {
        UUID eventId = UUID.randomUUID();
        var rec = record("inventory-events", eventId, "StockLevelLow", """
                {"offerId":"%s","sku":"FS-1","available":1,"reorderPoint":5,"sellerCompanyId":"%s","notify":[]}"""
                .formatted(UUID.randomUUID(), SELLER));
        consumer.onInventoryEvent(rec);
        consumer.onInventoryEvent(rec);
        verify(dispatcher).dispatch(eq(eventId), argThat((List<NotificationIntent> l) -> l.size() == 1
                && l.getFirst().companyId().equals(SELLER) && "low-stock".equals(l.getFirst().template())));
    }

    @Test
    void notNotificationWorthyAndUnreadableMessagesAreSkippedWithoutMarker() {
        consumer.onInventoryEvent(record("inventory-events", UUID.randomUUID(), "OfferUpserted",
                "{\"offerId\":\"%s\"}".formatted(UUID.randomUUID())));
        consumer.onIntegrationEvent(new ConsumerRecord<>("integration-events", 0, 1L, "k", "not json"));
        consumer.onAnalyticsEvent(record("analytics-events", UUID.randomUUID(), "CompanyRiskScored",
                "{\"companyId\":\"%s\",\"tier\":\"B\"}".formatted(SELLER)));
        verifyNoInteractions(idempotent, dispatcher);
    }

    @Test
    void companyVerifiedCancelsPendingReverificationReminders() {
        consumer.onUserAlert(record("user-events", UUID.randomUUID(), "CompanyVerified", """
                {"companyId":"%s","name":"AGRO","capabilities":["SELL"],"verifiedAt":"2026-11-27T10:00:00Z"}"""
                .formatted(SELLER)));
        verify(dispatcher).cancelReverificationReminders(SELLER);
        verify(dispatcher).dispatch(any(), anyList());
    }

    @Test
    void reverificationRequiredDoesNotCancelAnything() {
        consumer.onUserAlert(record("user-events", UUID.randomUUID(), "CompanyReverificationRequired", """
                {"companyId":"%s","reason":"PERIODIC","dueAt":"2026-12-11T10:00:00Z","changes":[]}"""
                .formatted(SELLER)));
        verify(dispatcher, never()).cancelReverificationReminders(any());
        verify(dispatcher).dispatch(any(), anyList());
    }

    @Test
    void shipmentPlannedFeedsTheProjectionBeforeRouting() {
        var rec = record("logistics-events", UUID.randomUUID(), "ShipmentPlanned", """
                {"shipmentId":"%s","shipmentNumber":"DST/1","tripId":"%s","sellerCompanyId":"%s"}"""
                .formatted(UUID.randomUUID(), UUID.randomUUID(), SELLER));
        consumer.onDomainEvent(rec);
        verify(shipments).record(argThat(e -> "ShipmentPlanned".equals(e.eventType())));
        consumer.onRfqEvent(record("rfq-events", UUID.randomUUID(), "BidSubmitted", """
                {"rfqId":"%s","rfqNumber":"ZO/1","buyerCompanyId":"%s","sellerCompanyId":"%s","revision":1}"""
                .formatted(UUID.randomUUID(), PLATFORM, SELLER)));
        verify(shipments).record(any());
    }

    @Test
    void userProjectionEventsStillFeedTheRecipients() {
        UUID user = UUID.randomUUID();
        when(idempotent.runOnce(any(), eq(DomainEventsConsumer.CONSUMER_RECIPIENTS), any())).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(2)).run();
            return true;
        });
        consumer.onUserEvent(record("user-events", UUID.randomUUID(), "UserInvited", """
                {"userId":"%s","companyId":"%s","email":"a@b.pl","roles":["PURCHASER"],"active":true}"""
                .formatted(user, SELLER)));
        verify(recipients).upsertFromEvent(eq(user), eq(SELLER), eq(List.of("PURCHASER")), eq("a@b.pl"), eq(true));
        consumer.onUserAlert(record("user-events", UUID.randomUUID(), "UserInvited", """
                {"userId":"%s","companyId":"%s","email":"a@b.pl","roles":["PURCHASER"],"active":true}"""
                .formatted(user, SELLER)));
        verifyNoInteractions(dispatcher);
    }

    @Test
    @SuppressWarnings("unchecked")
    void stockEventsOfAProductWithoutOfferNeverFailAndOnlyLowStockNotifies() {
        UUID product = UUID.randomUUID();
        UUID company = UUID.randomUUID();
        UUID warehouse = UUID.randomUUID();
        UUID doc = UUID.randomUUID();
        UUID lowId = UUID.randomUUID();
        UUID pzkId = UUID.randomUUID();
        consumer.onInventoryEvent(record("inventory-events", UUID.randomUUID(), "StockReceived", """
                {"warehouseId":"%s","productId":"%s","offerId":"%s","batchNumber":"B1","qty":12,"expiryDate":null,
                 "documentId":"%s","unitCostNet":"4.50"}""".formatted(warehouse, product, product, doc)));
        consumer.onInventoryEvent(record("inventory-events", UUID.randomUUID(), "StockConsumed", """
                {"reservationId":"%s","wzNumber":"WZ/1","consumedAfterRelease":false,"movements":[{"offerId":"%s",
                 "batchNumber":"B1","qty":2,"unitCostNet":"4.50"}],"cogsNet":"9.00"}""".formatted(UUID.randomUUID(), product)));
        consumer.onInventoryEvent(record("inventory-events", pzkId, "CostAdjusted", """
                {"documentId":"%s","number":"PZK/1","offerId":"%s","batchNumber":"B1","consumedQty":2,
                 "cogsAdjustmentNet":"0.20","orderShares":[]}""".formatted(doc, product)));
        consumer.onInventoryEvent(record("inventory-events", UUID.randomUUID(), "StockAdjusted", """
                {"documentId":"%s","number":"RW/1","type":"RW","warehouseId":"%s",
                 "lines":[{"offerId":"%s","qty":-1,"unitCostNet":"4.50","reason":"LOSS"}],"valueNet":"4.50"}"""
                .formatted(doc, warehouse, product)));
        consumer.onInventoryEvent(record("inventory-events", UUID.randomUUID(), "ProductUpserted", """
                {"productId":"%s","companyId":"%s","sku":"SKU-1","name":"Klej","gtin":null,"baseUnit":"szt",
                 "vatRate":"23","groupName":null,"brand":null,"status":"ACTIVE","published":false}"""
                .formatted(product, company)));
        // the PZK document notice (tenant = the seller) is the only one of these that notifies; none throws
        verify(dispatcher).dispatch(eq(pzkId), argThat((List<NotificationIntent> l) -> l.size() == 1
                && l.getFirst().companyId().equals(SELLER)));

        consumer.onInventoryEvent(record("inventory-events", lowId, "StockLevelLow", """
                {"productId":"%s","offerId":"%s","sku":"SKU-1","warehouseId":"%s","available":3,"reorderPoint":5,
                 "sellerCompanyId":"%s","notify":["WAREHOUSE"]}""".formatted(product, product, warehouse, company)));
        verify(dispatcher).dispatch(eq(lowId), argThat((List<NotificationIntent> l) -> l.size() == 1
                && l.getFirst().companyId().equals(company) && "low-stock".equals(l.getFirst().template())));
        verifyNoMoreInteractions(dispatcher);
    }
}
