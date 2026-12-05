package com.marianciuc.nexifly.inventory.plan;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.inventory.common.JsonText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;

/**
 * {@code CompanyEntitlementsChanged} from {@code user-events} (producer: users) → {@link EntitlementsProjection}.
 * Idempotent per eventId; an older version never overwrites a newer one. When an applied event leaves the company
 * without MARKET, its active offers are paused (they are not resumed when MARKET comes back).
 */
@Component
public class EntitlementsListener {

    static final String GROUP = "inventory-entitlements";
    private static final Logger log = LoggerFactory.getLogger(EntitlementsListener.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Envelope(UUID eventId, String eventType, JsonNode payload) {
    }

    private final IdempotentConsumer idempotent;
    private final EntitlementsProjection projection;
    private final OfferPauser offers;

    public EntitlementsListener(IdempotentConsumer idempotent, EntitlementsProjection projection, OfferPauser offers) {
        this.idempotent = idempotent;
        this.projection = projection;
        this.offers = offers;
    }

    @KafkaListener(topics = "user-events", groupId = GROUP)
    public void onMessage(String message) {
        Envelope env;
        EntitlementsPayload payload;
        Entitlements entitlements;
        try {
            env = JsonText.mapper().readValue(message, Envelope.class);
            if (env.eventId() == null || !EntitlementsPayload.EVENT_TYPE.equals(env.eventType())
                    || env.payload() == null) {
                return;
            }
            payload = JsonText.mapper().readerFor(EntitlementsPayload.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(env.payload());
            entitlements = payload.toEntitlements();
        } catch (RuntimeException e) {
            log.warn("Skipping unparseable user event: {}", e.getMessage());
            return;
        }
        if (payload.companyId() == null) {
            return;
        }
        // One transaction (IdempotentConsumer's TransactionTemplate on the JPA transaction manager; apply and
        // pauseAllForCompany join it): the upsert's row lock is held until the pause commits, so an offer activation
        // that passed the MARKET gate (same row lock) is either committed before the pause or sees MARKET off.
        idempotent.runOnce(env.eventId(), GROUP, () -> {
            if (!projection.apply(payload)) {
                log.info("Stale entitlements v{} ignored for company {}", payload.version(), payload.companyId());
                return;
            }
            log.info("Entitlements v{} ({}) applied for company {}", payload.version(), entitlements.plan(),
                    payload.companyId());
            if (!entitlements.has(PlanModule.MARKET)) {
                int paused = offers.pauseAllForCompany(payload.companyId());
                if (paused > 0) {
                    log.info("MARKET off for company {}: {} offers paused", payload.companyId(), paused);
                }
            }
        });
    }
}
