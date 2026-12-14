package com.marianciuc.nexifly.integration.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.marianciuc.nexifly.integration.apikey.ApiKeysStale;
import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookService;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.json.JsonMapper;

/** WS-0b: a blocked company loses its API keys in Redis at once, not at the next reconcile. */
class CompanyBlockedApiKeysTest {

    @Test
    void blockingRevokesTheConnectionsAndAsksForARedisSync() throws Exception {
        ConnectionRepository connections = mock(ConnectionRepository.class);
        DomainEventHandler handler = new DomainEventHandler(mock(WebhookService.class), mock(WebhookRepository.class),
                connections, mock(OrderPartyRepository.class), JsonMapper.builder().build(), Clock.systemUTC());
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        handler.setPublisher(publisher);
        UUID company = UUID.randomUUID();

        handler.handle(JsonMapper.builder().build().readTree("""
                {"eventId":"%s","eventType":"CompanyBlocked","payload":{"companyId":"%s"}}"""
                .formatted(UUID.randomUUID(), company)));

        verify(connections).revokeAllOfCompany(org.mockito.ArgumentMatchers.eq(company), any());
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(event.capture());
        assertThat(event.getValue()).isEqualTo(new ApiKeysStale(company));
    }
}
