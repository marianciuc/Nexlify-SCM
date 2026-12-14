package com.marianciuc.nexifly.integration.plan;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.integration.apikey.ApiKeysStale;
import java.util.UUID;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code CompanyEntitlementsChanged} from {@code user-events} (producer: users) → {@link EntitlementsProjection}.
 * Idempotent per eventId; an older version never overwrites a newer one.
 */
@Component
@ConditionalOnProperty(name = "nexlify.integration.consumer.enabled", havingValue = "true", matchIfMissing = true)
public class EntitlementsListener {

    static final String GROUP = "integration-entitlements";
    private static final Logger log = LoggerFactory.getLogger(EntitlementsListener.class);
    private static final JsonMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Envelope(UUID eventId, String eventType, JsonNode payload) {
    }

    private final IdempotentConsumer idempotent;
    private final EntitlementsProjection projection;

    public EntitlementsListener(IdempotentConsumer idempotent, EntitlementsProjection projection) {
        this.idempotent = idempotent;
        this.projection = projection;
    }

    private ApplicationEventPublisher events;

    /** WS-0b: setter injection keeps the constructor signature (ArchUnit freeze store). */
    @Autowired
    void setEvents(ApplicationEventPublisher events) {
        this.events = events;
    }

    @KafkaListener(topics = "user-events", groupId = GROUP)
    public void onMessage(String message) {
        Envelope env;
        EntitlementsPayload payload;
        try {
            env = MAPPER.readValue(message, Envelope.class);
            if (env.eventId() == null || !EntitlementsPayload.EVENT_TYPE.equals(env.eventType())
                    || env.payload() == null) {
                return;
            }
            payload = MAPPER.readerFor(EntitlementsPayload.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(env.payload());
            payload.toEntitlements();
        } catch (RuntimeException e) {
            log.warn("Skipping unparseable user event: {}", e.getMessage());
            return;
        }
        if (payload.companyId() == null) {
            return;
        }
        idempotent.runOnce(env.eventId(), GROUP, () -> {
            if (projection.apply(payload)) {
                if (events != null) {
                    events.publishEvent(new ApiKeysStale(payload.companyId()));
                }
                log.info("Entitlements v{} ({}) applied for company {}", payload.version(), payload.plan(),
                        payload.companyId());
            } else {
                log.info("Stale entitlements v{} ignored for company {}", payload.version(), payload.companyId());
            }
        });
    }
}
