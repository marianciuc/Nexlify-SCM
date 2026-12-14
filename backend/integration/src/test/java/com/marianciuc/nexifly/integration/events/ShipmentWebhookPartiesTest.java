package com.marianciuc.nexifly.integration.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookService;

import tools.jackson.databind.json.JsonMapper;

/** WS-6 §5.10: webhooks of a delivered shipment go to the order parties, never to the carrier of the envelope. */
class ShipmentWebhookPartiesTest {

    static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final UUID PARTNER = UUID.fromString("00000000-0000-0000-0000-000000000030");

    final WebhookService webhooks = mock(WebhookService.class);
    final JsonMapper json = JsonMapper.builder().build();
    final DomainEventHandler handler = new DomainEventHandler(webhooks, mock(WebhookRepository.class),
            mock(ConnectionRepository.class), mock(OrderPartyRepository.class), json, Clock.systemUTC());

    @SuppressWarnings("unchecked")
    private Set<UUID> delivered(UUID seller, String carrierFields) {
        String env = """
                {"eventId":"%s","eventType":"ShipmentDelivered","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z",
                 "tenantId":"%s","payload":{"orderId":"%s","kind":"ORDER","buyerCompanyId":"%s","sellerCompanyId":"%s"%s}}"""
                .formatted(UUID.randomUUID(), PARTNER, UUID.randomUUID(), BUYER, seller, carrierFields);
        handler.handle(json.readTree(env));
        ArgumentCaptor<Set<UUID>> companies = ArgumentCaptor.forClass(Set.class);
        verify(webhooks).enqueue(companies.capture(), eq("shipment.delivered"), any(), any(), any());
        return companies.getValue();
    }

    @Test
    void integrationWebhooksUsePayloadParties() {
        assertThat(delivered(SELLER, ",\"carrierCompanyId\":\"" + PARTNER + "\",\"carrierKind\":\"PARTNER\""))
                .containsExactlyInAnyOrder(BUYER, SELLER);
    }
}
