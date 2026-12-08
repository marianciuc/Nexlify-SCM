package com.marianciuc.nexifly.analytics.forecast.ingest;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.analytics.plan.AnalyticsEntitlements;
import com.marianciuc.nexifly.analytics.projection.Json;
import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Own consumer group {@code analytics-demand} (spec 5.2): direct sales and purchases of inventory and the plan
 * entitlements of users. {@code auto-offset-reset: earliest} makes the first start replay the retained topics. Event
 * types of other consumers are ignored without a {@code processed_events} marker.
 */
@Slf4j
@Component
public class DemandEventListener {

    static final String SALE = "DirectSaleIssued";
    static final String PURCHASE = "DirectPurchaseReceived";
    private static final Set<String> HANDLED = Set.of(SALE, PURCHASE, EntitlementsPayload.EVENT_TYPE);

    private final IdempotentConsumer idempotentConsumer;
    private final DirectTradeProjector trade;
    private final AnalyticsEntitlements entitlements;
    private final JsonMapper mapper;
    private final String consumerGroup;

    public DemandEventListener(IdempotentConsumer idempotentConsumer, DirectTradeProjector trade,
                               AnalyticsEntitlements entitlements, JsonMapper mapper,
                               @Value("${nexlify.analytics.demand.consumer-group:analytics-demand}") String consumerGroup) {
        this.idempotentConsumer = idempotentConsumer;
        this.trade = trade;
        this.entitlements = entitlements;
        this.mapper = mapper;
        this.consumerGroup = consumerGroup;
    }

    @KafkaListener(topics = "#{'${nexlify.analytics.demand.topics}'.split(',')}",
            groupId = "${nexlify.analytics.demand.consumer-group:analytics-demand}")
    public void onMessage(ConsumerRecord<String, String> record) {
        handle(record.value());
    }

    /** Visible for tests: one raw message; true when it was applied (false for other types and duplicates). */
    public boolean handle(String message) {
        if (message == null || message.isBlank()) {
            return false;
        }
        JsonNode envelope;
        try {
            envelope = mapper.readTree(message);
        } catch (JacksonException e) {
            log.warn("Demand projection: skipping non-JSON message: {}", e.getOriginalMessage());
            return false;
        }
        String type = Json.text(envelope, "eventType", "type");
        if (type == null || !HANDLED.contains(type)) {
            return false;
        }
        EntitlementsPayload plan = null;
        if (EntitlementsPayload.EVENT_TYPE.equals(type)) {
            plan = entitlementsOf(envelope);
            if (plan == null) {
                return false;
            }
        }
        UUID eventId = Json.uuid(envelope, "eventId");
        if (eventId == null) {
            eventId = UUID.nameUUIDFromBytes(message.getBytes(StandardCharsets.UTF_8));
        }
        EntitlementsPayload entitlementsPayload = plan;
        return idempotentConsumer.runOnce(eventId, consumerGroup, () -> {
            if (entitlementsPayload != null) {
                entitlements.apply(entitlementsPayload);
            } else {
                trade.apply(envelope);
            }
        });
    }

    private EntitlementsPayload entitlementsOf(JsonNode envelope) {
        JsonNode p = Json.field(envelope, "payload");
        UUID company = Json.uuid(p, "companyId");
        String plan = Json.text(p, "plan");
        Integer version = Json.integer(p, "version");
        if (company == null || plan == null || version == null) {
            log.warn("Demand projection: unusable CompanyEntitlementsChanged skipped");
            return null;
        }
        EntitlementsPayload payload = new EntitlementsPayload(company, version, plan, strings(p, "modules"),
                strings(p, "features"), Json.integer(p, "maxWarehouses"), Json.integer(p, "maxUsers"),
                Json.integer(p, "maxDocumentsPerMonth"));
        try {
            payload.toEntitlements();
        } catch (IllegalArgumentException e) {
            log.warn("Demand projection: unknown plan {} skipped", plan);
            return null;
        }
        return payload;
    }

    private static List<String> strings(JsonNode node, String name) {
        List<String> out = new ArrayList<>();
        JsonNode array = Json.field(node, name);
        if (array != null && array.isArray()) {
            array.forEach(v -> out.add(v.asString()));
        }
        return out;
    }
}
