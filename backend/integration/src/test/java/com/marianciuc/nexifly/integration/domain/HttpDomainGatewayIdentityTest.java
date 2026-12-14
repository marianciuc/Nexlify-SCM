package com.marianciuc.nexifly.integration.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * ADR-005: imports call the domains as SYSTEM_INTERNAL (the only identity for which {@code X-Acting-Company-Id} is
 * honoured), exports with the caller's propagated JWT.
 */
class HttpDomainGatewayIdentityTest {

    static final UUID ACTING = UUID.fromString("00000000-0000-0000-0000-000000000020");

    final RestClient.Builder systemBuilder = RestClient.builder();
    final RestClient.Builder userBuilder = RestClient.builder();
    final MockRestServiceServer systemServer = MockRestServiceServer.bindTo(systemBuilder).build();
    final MockRestServiceServer userServer = MockRestServiceServer.bindTo(userBuilder).build();

    HttpDomainGateway gateway() {
        InternalRestClients clients = mock(InternalRestClients.class);
        when(clients.systemBuilder()).thenReturn(systemBuilder);
        when(clients.builder()).thenReturn(userBuilder);
        IntegrationProperties props = new IntegrationProperties("http://inventory", "http://orders", "http://billing", "http://users",
                null, null, null, null, null);
        return new HttpDomainGateway(props, JsonMapper.builder().build(), clients);
    }

    @Test
    void importGoesThroughTheSystemClientWithActingCompany() {
        HttpDomainGateway gateway = gateway();
        systemServer.expect(requestTo("http://orders/api/v1/orders/imports"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Acting-Company-Id", ACTING.toString()))
                .andExpect(header("Idempotency-Key", "ik-1"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":\"o-1\"}"));

        DomainResult result = gateway.apply("ORDERS", new ActingCompany(ACTING, UUID.randomUUID(), List.of("COMPANY_ADMIN"),
                List.of("BUY")), "EXT-1", Map.of("qty", "1"), "ik-1");

        assertThat(result.status()).isEqualTo(DomainResult.Status.APPLIED);
        systemServer.verify();
        userServer.verify(); // nothing went through the propagating client
    }

    @Test
    void exportReadsWithTheCallersClient() {
        HttpDomainGateway gateway = gateway();
        userServer.expect(requestTo("http://billing/api/v1/billing/invoices"))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
                        .body("[{\"number\":\"FV/1\"}]"));

        List<Map<String, Object>> rows = gateway.fetch("INVOICES", new ActingCompany(ACTING, UUID.randomUUID(),
                List.of("COMPANY_ADMIN"), List.of("SELL")));

        assertThat(rows).containsExactly(Map.of("number", "FV/1"));
        userServer.verify();
        systemServer.verify();
    }
}
