package com.marianciuc.nexifly.logistic.carrier;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code user-events} (producer: users) in consumer group {@code logistic-user-events}: {@code CompanyEntitlementsChanged}
 * feeds {@link LogisticEntitlements}; {@code UserInvited} / {@code UserRolesChanged} feed the driver profiles of partner
 * fleets ({@link DriverAccounts}). Exactly-once effect per eventId through {@link IdempotentConsumer}.
 */
@Component
public class UserEventsListener {

    private static final Logger log = LoggerFactory.getLogger(UserEventsListener.class);

    private final IdempotentConsumer idempotent;
    private final LogisticEntitlements entitlements;
    private final DriverAccounts accounts;
    private final ObjectMapper mapper;
    private final String group;

    public UserEventsListener(IdempotentConsumer idempotent, LogisticEntitlements entitlements, DriverAccounts accounts,
                              ObjectMapper mapper,
                              @Value("${logistics.user-events.consumer-group:logistic-user-events}") String group) {
        this.idempotent = idempotent;
        this.entitlements = entitlements;
        this.accounts = accounts;
        this.mapper = mapper;
        this.group = group;
    }

    @KafkaListener(topics = "user-events", groupId = "${logistics.user-events.consumer-group:logistic-user-events}")
    public void onMessage(String message) {
        handle(message);
    }

    /** True when the event changed local state (not a replay, not stale, not an event type of no interest). */
    public boolean handle(String message) {
        JsonNode envelope;
        UUID eventId;
        String eventType;
        try {
            envelope = mapper.readTree(message);
            eventType = envelope.path("eventType").asString("");
            eventId = UUID.fromString(envelope.path("eventId").asString(""));
        } catch (RuntimeException e) {
            log.warn("Skipping unparseable user event: {}", e.getMessage());
            return false;
        }
        if (EntitlementsPayload.EVENT_TYPE.equals(eventType)) {
            return companyEntitlementsChanged(eventId, envelope.path("payload"));
        }
        if ("UserInvited".equals(eventType) || "UserRolesChanged".equals(eventType)) {
            return userChanged(eventId, occurredAt(envelope), envelope.path("payload"));
        }
        return false;
    }

    private boolean userChanged(UUID eventId, Instant occurredAt, JsonNode payload) {
        AtomicBoolean applied = new AtomicBoolean();
        idempotent.runOnce(eventId, group, () -> applied.set(accounts.apply(payload, occurredAt)));
        return applied.get();
    }

    private static Instant occurredAt(JsonNode envelope) {
        try {
            JsonNode node = envelope.path("occurredAt");
            if (node.isNumber()) {
                double seconds = node.asDouble();
                return Instant.ofEpochSecond((long) seconds, (long) ((seconds % 1) * 1_000_000_000L));
            }
            String value = node.asString("");
            return value.isEmpty() ? null : Instant.parse(value);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private boolean companyEntitlementsChanged(UUID eventId, JsonNode payloadNode) {
        EntitlementsPayload payload;
        try {
            payload = mapper.readerFor(EntitlementsPayload.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(payloadNode);
            payload.toEntitlements();
        } catch (RuntimeException e) {
            log.warn("Skipping unparseable entitlements event: {}", e.getMessage());
            return false;
        }
        if (payload.companyId() == null) {
            return false;
        }
        AtomicBoolean applied = new AtomicBoolean();
        idempotent.runOnce(eventId, group, () -> {
            if (entitlements.apply(payload)) {
                applied.set(true);
                log.info("Entitlements v{} applied for company {}", payload.version(), payload.companyId());
            } else {
                log.info("Stale entitlements v{} ignored for company {}", payload.version(), payload.companyId());
            }
        });
        return applied.get();
    }
}
