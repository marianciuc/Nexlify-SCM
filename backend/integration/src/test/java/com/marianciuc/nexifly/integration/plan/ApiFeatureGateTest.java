package com.marianciuc.nexifly.integration.plan;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyTimeAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** WS-0: creating a connection needs the plan feature API; reading, revoking and using existing ones does not. */
@WebMvcTest(controllers = ConnectionController.class)
@Import({SecurityConfig.class, ConnectionService.class})
@ImportAutoConfiguration({NexlifyWebAutoConfiguration.class, TestJwtDecoderAutoConfiguration.class,
        NexlifyJwtAutoConfiguration.class, NexlifySecurityAutoConfiguration.class, NexlifyTimeAutoConfiguration.class})
class ApiFeatureGateTest {

    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final String BODY = "{\"name\":\"ERP\",\"type\":\"CSV_API\",\"scopes\":[\"OFFERS\"]}";

    @Autowired
    MockMvc mvc;
    @MockitoBean
    EntitlementsProjection projection;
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

    private static String admin() {
        return TestJwts.bearer(UUID.randomUUID().toString(), COMPANY.toString(), "COMPANY_ADMIN", "SELL");
    }

    private static Entitlements pro() {
        return new EntitlementsPayload(COMPANY, 1, "MAGAZYN_PRO", List.of("MARKET"), List.of("API"), null, 10, null)
                .toEntitlements();
    }

    private ConnectionEn existing(String status) {
        ConnectionEn c = new ConnectionEn();
        c.setId(UUID.randomUUID());
        c.setCompanyId(COMPANY);
        c.setName("ERP");
        c.setType("CSV_API");
        c.setScopes("OFFERS");
        c.setKeyMask("nx_live_…7f3a");
        c.setStatus(status);
        c.setCreatedAt(Instant.parse("2026-11-22T07:14:00Z"));
        when(connections.findById(c.getId())).thenReturn(Optional.of(c));
        return c;
    }

    @Test
    void createConnection_withoutApiFeature_is402() throws Exception {
        when(projection.forCompany(COMPANY)).thenReturn(Entitlements.startDefaults());

        mvc.perform(post("/api/v1/integrations/connections").header("Authorization", admin())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("FEATURE_NOT_IN_PLAN"))
                .andExpect(jsonPath("$.feature").value("API"));
        verify(connections, never()).save(any());
    }

    @Test
    void createConnection_onPro_passes() throws Exception {
        when(projection.forCompany(COMPANY)).thenReturn(pro());
        when(connections.save(any(ConnectionEn.class))).thenAnswer(inv -> inv.getArgument(0));

        mvc.perform(post("/api/v1/integrations/connections").header("Authorization", admin())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().is2xxSuccessful())
                .andExpect(jsonPath("$.secret").exists());
    }

    @Test
    void revokeAndList_workWithoutFeature() throws Exception {
        when(projection.forCompany(COMPANY)).thenReturn(Entitlements.startDefaults());
        ConnectionEn c = existing(ConnectionEn.ACTIVE);
        when(connections.findByCompanyIdOrderByCreatedAtDesc(COMPANY)).thenReturn(List.of(c));

        mvc.perform(get("/api/v1/integrations/connections").header("Authorization", admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(c.getId().toString()));
        mvc.perform(post("/api/v1/integrations/connections/{id}/revoke", c.getId()).header("Authorization", admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVOKED"));
    }
}
