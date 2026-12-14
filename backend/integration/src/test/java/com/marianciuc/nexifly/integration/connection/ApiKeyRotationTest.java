package com.marianciuc.nexifly.integration.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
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
import com.marianciuc.nexifly.integration.importing.ImportJobRepository;
import com.marianciuc.nexifly.integration.importing.ImportRowRepository;
import com.marianciuc.nexifly.integration.plan.EntitlementsProjection;
import com.marianciuc.nexifly.integration.support.Hashing;
import com.marianciuc.nexifly.integration.webhook.WebhookDeliveryRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** WS-0b: rotation and the keys' registry updates, through the real controller and service. */
@WebMvcTest(controllers = ConnectionController.class)
@Import({SecurityConfig.class, ConnectionService.class})
@ImportAutoConfiguration({NexlifyWebAutoConfiguration.class, TestJwtDecoderAutoConfiguration.class,
        NexlifyJwtAutoConfiguration.class, NexlifySecurityAutoConfiguration.class, NexlifyTimeAutoConfiguration.class})
class ApiKeyRotationTest {

    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000020");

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
    WebhookDeliveryRepository deliveries;
    @MockitoBean
    ApiKeySync apiKeySync;

    static String admin() {
        return TestJwts.bearer(UUID.randomUUID().toString(), COMPANY.toString(), "COMPANY_ADMIN", "SELL");
    }

    void plan(boolean api) {
        when(projection.forCompany(COMPANY)).thenReturn(api
                ? new EntitlementsPayload(COMPANY, 1, "MAGAZYN_PRO", List.of("MARKET"), List.of("API"), null, 10, null)
                        .toEntitlements()
                : Entitlements.startDefaults());
    }

    ConnectionEn existing(String status, String hash) {
        ConnectionEn c = new ConnectionEn();
        c.setId(UUID.randomUUID());
        c.setCompanyId(COMPANY);
        c.setName("ERP");
        c.setType("CSV_API");
        c.setScopes("OFFERS");
        c.setKeyHash(hash);
        c.setKeyMask("nx_live_…7f3a");
        c.setStatus(status);
        c.setCreatedAt(Instant.parse("2026-11-22T07:14:00Z"));
        when(connections.findById(c.getId())).thenReturn(Optional.of(c));
        when(connections.save(any(ConnectionEn.class))).thenAnswer(i -> i.getArgument(0));
        return c;
    }

    @Test
    void rotateWithoutGraceReplacesTheKeyAndRetiresTheOldHash() throws Exception {
        plan(true);
        String oldHash = Hashing.sha256Hex("nx_live_old");
        ConnectionEn c = existing(ConnectionEn.ACTIVE, oldHash);

        String body = mvc.perform(post("/api/v1/integrations/connections/{id}/rotate", c.getId())
                        .header("Authorization", admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secret").value(org.hamcrest.Matchers.startsWith("nx_live_")))
                .andExpect(jsonPath("$.connection.rotatedAt").exists())
                .andReturn().getResponse().getContentAsString();

        String secret = com.jayway.jsonpath.JsonPath.read(body, "$.secret");
        assertThat(c.getKeyHash()).isEqualTo(Hashing.sha256Hex(secret)).isNotEqualTo(oldHash);
        assertThat(c.getPreviousKeyHash()).isNull();
        assertThat(body).doesNotContain(oldHash).doesNotContain(c.getKeyHash());
        verify(apiKeySync).publishAfterCommit(c, oldHash);
    }

    @Test
    void rotateWithGraceKeepsTheOldKeyUntilItExpires() throws Exception {
        plan(true);
        String oldHash = Hashing.sha256Hex("nx_live_old2");
        ConnectionEn c = existing(ConnectionEn.ACTIVE, oldHash);

        mvc.perform(post("/api/v1/integrations/connections/{id}/rotate", c.getId()).header("Authorization", admin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"graceMinutes\":60}"))
                .andExpect(status().isOk());

        assertThat(c.getPreviousKeyHash()).isEqualTo(oldHash);
        assertThat(c.getPreviousKeyExpiresAt()).isAfter(Instant.now().plusSeconds(59 * 60));
        ArgumentCaptor<String[]> retired = ArgumentCaptor.forClass(String[].class);
        verify(apiKeySync).publishAfterCommit(any(ConnectionEn.class), retired.capture());
        assertThat(retired.getValue()).isEmpty();
    }

    @Test
    void graceOutOfRangeIs400() throws Exception {
        plan(true);
        ConnectionEn c = existing(ConnectionEn.ACTIVE, "h");
        mvc.perform(post("/api/v1/integrations/connections/{id}/rotate", c.getId()).header("Authorization", admin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"graceMinutes\":5000}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rotateWithoutTheApiFeatureIs402() throws Exception {
        plan(false);
        ConnectionEn c = existing(ConnectionEn.ACTIVE, "h");
        mvc.perform(post("/api/v1/integrations/connections/{id}/rotate", c.getId()).header("Authorization", admin()))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("FEATURE_NOT_IN_PLAN"));
        verify(apiKeySync, never()).publishAfterCommit(any());
    }

    @Test
    void revokedConnectionCannotBeRotated() throws Exception {
        plan(true);
        ConnectionEn c = existing(ConnectionEn.REVOKED, "h");
        mvc.perform(post("/api/v1/integrations/connections/{id}/rotate", c.getId()).header("Authorization", admin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONNECTION_REVOKED"));
    }

    @Test
    void foreignConnectionIs404() throws Exception {
        plan(true);
        ConnectionEn c = existing(ConnectionEn.ACTIVE, "h");
        c.setCompanyId(UUID.randomUUID());
        mvc.perform(post("/api/v1/integrations/connections/{id}/rotate", c.getId()).header("Authorization", admin()))
                .andExpect(status().isNotFound());
    }

    @Test
    void revokePublishesTheRemovalAndForgetsThePreviousKey() throws Exception {
        plan(true);
        ConnectionEn c = existing(ConnectionEn.ACTIVE, "h");
        c.setPreviousKeyHash("old");
        mvc.perform(post("/api/v1/integrations/connections/{id}/revoke", c.getId()).header("Authorization", admin()))
                .andExpect(status().isOk());
        assertThat(c.getPreviousKeyHash()).isNull();
        verify(apiKeySync).publishAfterCommit(c);
    }

    @Test
    void createPublishesTheNewKey() throws Exception {
        plan(true);
        when(connections.save(any(ConnectionEn.class))).thenAnswer(i -> i.getArgument(0));
        mvc.perform(post("/api/v1/integrations/connections").header("Authorization", admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ERP\",\"type\":\"CSV_API\",\"scopes\":[\"OFFERS\"]}"))
                .andExpect(status().isCreated());
        verify(apiKeySync).publishAfterCommit(any(ConnectionEn.class));
    }
}
