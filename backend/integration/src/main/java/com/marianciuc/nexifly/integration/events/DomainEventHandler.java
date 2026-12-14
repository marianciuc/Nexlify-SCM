package com.marianciuc.nexifly.integration.events;

import com.marianciuc.nexifly.integration.apikey.ApiKeysStale;
import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookEn;
import com.marianciuc.nexifly.integration.webhook.WebhookRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookService;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Translates domain events (published language of the domains) into public webhook events — the outgoing half of
 * the ACL. Runs inside {@code IdempotentConsumer.runOnce}, so a redelivered event creates no second delivery.
 */
@Component
public class DomainEventHandler {

    /** Domain eventType → public webhook event (frontend {@code WebhookEvent}). */
    static final Map<String, String> WEBHOOK_EVENTS = Map.of(
            "OrderStatusChanged", "order.status_changed",
            "InvoiceIssued", "invoice.issued",
            "ShipmentDelivered", "shipment.delivered",
            "RfqAwarded", "rfq.awarded");

    private final WebhookService webhooks;
    private final WebhookRepository webhookRepository;
    private final ConnectionRepository connections;
    private final OrderPartyRepository parties;
    private final JsonMapper json;
    private final Clock clock;

    public DomainEventHandler(WebhookService webhooks, WebhookRepository webhookRepository,
                              ConnectionRepository connections, OrderPartyRepository parties, JsonMapper json,
                              Clock clock) {
        this.webhooks = webhooks;
        this.webhookRepository = webhookRepository;
        this.connections = connections;
        this.parties = parties;
        this.json = json;
        this.clock = clock;
    }

    /** @return number of webhook deliveries created */
    public int handle(JsonNode envelope) {
        String eventType = envelope.path("eventType").asString("");
        JsonNode payload = envelope.path("payload");
        UUID eventId = UUID.fromString(envelope.path("eventId").asString());
        Instant occurredAt = parseInstant(envelope.path("occurredAt").asString(null));

        if ("OrderSubmitted".equals(eventType) || "OrderStatusChanged".equals(eventType)) {
            rememberParties(payload);
        }
        if ("CompanyBlocked".equals(eventType)) {
            blockCompany(uuid(payload.path("companyId")));
            return 0;
        }
        String webhookEvent = WEBHOOK_EVENTS.get(eventType);
        if (webhookEvent == null) {
            return 0;
        }
        if ("ShipmentDelivered".equals(eventType) && "DIRECT".equals(payload.path("kind").asString(""))) {
            return 0; // a partner's direct-sale delivery has no marketplace party (WS-6 §5.10)
        }
        Set<UUID> companies = involvedCompanies(payload);
        // The envelope tenant of logistics events is the carrier, not a party: never a fallback recipient there.
        if (companies.isEmpty() && !"ShipmentDelivered".equals(eventType)) {
            UUID tenant = uuid(envelope.path("tenantId"));
            if (tenant != null) {
                companies.add(tenant);
            }
        }
        Map<String, Object> data = payload.isObject()
                ? json.convertValue(payload, new TypeReference<LinkedHashMap<String, Object>>() {
                })
                : new LinkedHashMap<>();
        if (envelope.hasNonNull("eventVersion")) {
            data.putIfAbsent("eventVersion", envelope.path("eventVersion").asInt());
        }
        return webhooks.enqueue(companies, webhookEvent, eventId, occurredAt, data);
    }

    /**
     * Every {@code *CompanyId} field (buyer, seller, issuer…) except the carrier, plus the order parties for
     * order-scoped events. The carrier is a service provider, not a party to the order (WS-6 §5.10).
     */
    Set<UUID> involvedCompanies(JsonNode payload) {
        Set<UUID> companies = new LinkedHashSet<>();
        for (Map.Entry<String, JsonNode> e : payload.properties()) {
            if (e.getKey().endsWith("CompanyId") && !"carrierCompanyId".equals(e.getKey())) {
                UUID id = uuid(e.getValue());
                if (id != null) {
                    companies.add(id);
                }
            }
        }
        UUID orderId = uuid(payload.path("orderId"));
        if (orderId != null) {
            parties.findById(orderId).ifPresent(p -> {
                companies.add(p.getBuyerCompanyId());
                companies.add(p.getSellerCompanyId());
            });
        }
        return companies;
    }

    private void rememberParties(JsonNode payload) {
        UUID orderId = uuid(payload.path("orderId"));
        UUID buyer = uuid(payload.path("buyerCompanyId"));
        UUID seller = uuid(payload.path("sellerCompanyId"));
        if (orderId == null || buyer == null || seller == null) {
            return;
        }
        OrderPartyEn p = parties.findById(orderId).orElseGet(OrderPartyEn::new);
        p.setOrderId(orderId);
        p.setBuyerCompanyId(buyer);
        p.setSellerCompanyId(seller);
        if (payload.hasNonNull("orderNumber")) {
            p.setOrderNumber(payload.path("orderNumber").asString());
        }
        p.setUpdatedAt(clock.instant());
        parties.save(p);
    }

    private ApplicationEventPublisher publisher;

    /** WS-0b: setter injection keeps the constructor signature (ArchUnit freeze store). */
    @Autowired
    void setPublisher(ApplicationEventPublisher publisher) {
        this.publisher = publisher;
    }

    /** {@code CompanyBlocked}: machine access stops at once (spec 24 §9). */
    private void blockCompany(UUID companyId) {
        if (companyId == null) {
            return;
        }
        connections.revokeAllOfCompany(companyId, clock.instant());
        if (publisher != null) {
            publisher.publishEvent(new ApiKeysStale(companyId)); // the keys leave Redis now, not at the next reconcile
        }
        for (WebhookEn w : webhookRepository.findByCompanyIdOrderByCreatedAtAsc(companyId)) {
            w.setStatus(WebhookEn.DISABLED);
            w.setUpdatedAt(clock.instant());
            webhookRepository.save(w);
        }
    }

    private Instant parseInstant(String raw) {
        try {
            return raw == null ? clock.instant() : Instant.parse(raw);
        } catch (RuntimeException e) {
            return clock.instant();
        }
    }

    private static UUID uuid(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        try {
            return UUID.fromString(node.asString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
