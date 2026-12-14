package com.marianciuc.nexifly.integration.web;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyTimeAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.integration.config.SecurityConfig;
import com.marianciuc.nexifly.integration.connection.ConnectionController;
import com.marianciuc.nexifly.integration.connection.ConnectionEn;
import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.connection.ConnectionService;
import com.marianciuc.nexifly.integration.connection.MappingProfileRepository;
import com.marianciuc.nexifly.integration.connection.MappingStore;
import com.marianciuc.nexifly.integration.importing.ImportJobRepository;
import com.marianciuc.nexifly.integration.importing.ImportRowRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookDeliveryRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** ADR-005: the tenant is the JWT claim {@code company_id}; another company's connection answers 404. */
@WebMvcTest(controllers = ConnectionController.class)
@Import({SecurityConfig.class, ConnectionService.class})
@ImportAutoConfiguration({NexlifyWebAutoConfiguration.class, TestJwtDecoderAutoConfiguration.class,
        NexlifyJwtAutoConfiguration.class, NexlifySecurityAutoConfiguration.class, NexlifyTimeAutoConfiguration.class})
class TenantIsolationWebTest {

    static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-000000000030");

    @Autowired
    MockMvc mvc;
    @MockitoBean
    com.marianciuc.nexifly.integration.plan.EntitlementsProjection projection;
    @MockitoBean
    ConnectionRepository connections;
    @MockitoBean
    MappingProfileRepository profiles;
    @MockitoBean
    MappingStore mappings;
    @MockitoBean
    ImportJobRepository jobs;
    @MockitoBean
    ImportRowRepository rows;
    @MockitoBean
    WebhookRepository webhooks;
    @MockitoBean
    com.marianciuc.nexifly.integration.connection.ApiKeySync apiKeySync;
    @MockitoBean
    WebhookDeliveryRepository deliveries;

    @Test
    void foreignTenantGets404_ownerGets200() throws Exception {
        UUID id = UUID.randomUUID();
        ConnectionEn c = new ConnectionEn();
        c.setId(id);
        c.setCompanyId(OWNER);
        c.setName("ERP");
        c.setType("CSV_API");
        c.setScopes("OFFERS");
        c.setKeyMask("nx_live_…7f3a");
        c.setStatus(ConnectionEn.ACTIVE);
        c.setCreatedAt(Instant.parse("2026-11-22T07:14:00Z"));
        when(connections.findById(id)).thenReturn(Optional.of(c));

        mvc.perform(get("/api/v1/integrations/connections/{id}", id)
                        .header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(), OTHER.toString(),
                                "COMPANY_ADMIN", "SELL")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(get("/api/v1/integrations/connections/{id}", id)
                        .header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(), OWNER.toString(),
                                "COMPANY_ADMIN", "SELL")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()));
    }
}
