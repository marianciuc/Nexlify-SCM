package com.marianciuc.nexifly.integration.web;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyTimeAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.integration.config.SecurityConfig;
import com.marianciuc.nexifly.integration.connection.ConnectionController;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.CreatedConnection;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.FieldMapping;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.IntegrationConnection;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.IntegrationsSummary;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.MatchStats;
import com.marianciuc.nexifly.integration.connection.ConnectionService;
import com.marianciuc.nexifly.integration.export.ExportController;
import com.marianciuc.nexifly.integration.export.ExportDtos.ExportJob;
import com.marianciuc.nexifly.integration.export.ExportService;
import com.marianciuc.nexifly.integration.importing.ImportController;
import com.marianciuc.nexifly.integration.importing.ImportDtos.ImportJob;
import com.marianciuc.nexifly.integration.importing.ImportDtos.ImportRowIssue;
import com.marianciuc.nexifly.integration.importing.ImportDtos.IssueValue;
import com.marianciuc.nexifly.integration.importing.ImportService;
import com.marianciuc.nexifly.integration.importing.RowValidator;
import com.marianciuc.nexifly.integration.webhook.SsrfGuard;
import com.marianciuc.nexifly.integration.webhook.WebhookController;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.RotatedSecret;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.Webhook;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.WebhookDelivery;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.WebhookTestResult;
import com.marianciuc.nexifly.integration.webhook.WebhookService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Shape checks against {@code frontend/src/api/company/types.ts}, role guard and error codes. */
@WebMvcTest(controllers = {ConnectionController.class, ImportController.class, WebhookController.class,
        ExportController.class})
@Import(SecurityConfig.class)
@ImportAutoConfiguration({NexlifyWebAutoConfiguration.class, TestJwtDecoderAutoConfiguration.class,
        NexlifyJwtAutoConfiguration.class, NexlifySecurityAutoConfiguration.class, NexlifyTimeAutoConfiguration.class})
class ControllersWebTest {

    private static final String TENANT = "00000000-0000-0000-0000-000000000020";
    private static final Instant AT = Instant.parse("2026-11-22T07:14:00Z");

    @Autowired
    MockMvc mvc;
    @MockitoBean
    ConnectionService connections;
    @MockitoBean
    ImportService imports;
    @MockitoBean
    WebhookService webhooks;
    @MockitoBean
    ExportService exports;

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String roles) {
        return b.header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(), TENANT, roles, "SELL"))
                .header("Idempotency-Key", UUID.randomUUID().toString());
    }

    private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder b) {
        return as(b, "COMPANY_ADMIN");
    }

    private static IntegrationConnection connection() {
        return new IntegrationConnection("c1", "ERP Comarch Optima", "CSV_API", List.of("OFFERS", "RECEIPTS"),
                "nx_live_…7f3a", AT, "ACTIVE", AT, "Anna Kowalska", 600, null);
    }

    @Test
    void connectionsListIsBareArrayWithTsFields() throws Exception {
        when(connections.list()).thenReturn(List.of(connection()));
        mvc.perform(admin(get("/api/v1/integrations/connections")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value("c1"))
                .andExpect(jsonPath("$[0].type").value("CSV_API"))
                .andExpect(jsonPath("$[0].scopes[1]").value("RECEIPTS"))
                .andExpect(jsonPath("$[0].keyMask").value("nx_live_…7f3a"))
                .andExpect(jsonPath("$[0].lastUsedAt").value("2026-11-22T07:14:00Z"))
                .andExpect(jsonPath("$[0].createdBy").value("Anna Kowalska"))
                .andExpect(jsonPath("$[0].rateLimitPerMinute").value(600));
    }

    @Test
    void createConnectionReturnsSecretOnce() throws Exception {
        when(connections.create(any())).thenReturn(new CreatedConnection(connection(), "nx_live_SECRET"));
        mvc.perform(admin(post("/api/v1/integrations/connections")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ERP\",\"type\":\"CSV_API\",\"scopes\":[\"OFFERS\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.connection.status").value("ACTIVE"))
                .andExpect(jsonPath("$.secret").value("nx_live_SECRET"));
    }

    @Test
    void invalidConnectionInputIs400WithFieldErrors() throws Exception {
        mvc.perform(admin(post("/api/v1/integrations/connections")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"type\":\"FTP\",\"scopes\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void purchaserCannotManageIntegrations() throws Exception {
        mvc.perform(as(get("/api/v1/integrations/connections"), "PURCHASER"))
                .andExpect(status().isForbidden());
    }

    @Test
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/webhooks")).andExpect(status().isUnauthorized());
        // ADR-005: client-sent identity headers mean nothing, forged tokens are rejected
        mvc.perform(get("/api/v1/integrations/connections").header("X-User-Id", UUID.randomUUID().toString())
                        .header("X-Tenant-Id", TENANT).header("X-User-Roles", "COMPANY_ADMIN"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/integrations/connections").header("Authorization", TestJwts.builder()
                        .companyId(TENANT).roles("COMPANY_ADMIN").signedWithForeignKey().bearer()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void summaryAndMappingShapes() throws Exception {
        when(connections.summary()).thenReturn(new IntegrationsSummary(2, AT, 3, 99.2));
        when(connections.mapping("c1")).thenReturn(new FieldMapping("c1", "oferty.csv", ";", "UTF-8", 1248,
                RowValidator.DEFAULT_OFFER_MAPPING, new MatchStats(1231, 3, 14, 98.6), null));
        when(connections.saveMapping(eq("c1"), any())).thenReturn(new FieldMapping("c1", "oferty.csv", ";", "UTF-8",
                1248, RowValidator.DEFAULT_OFFER_MAPPING, new MatchStats(1231, 3, 14, 98.6), AT));
        mvc.perform(admin(get("/api/v1/integrations/summary")))
                .andExpect(jsonPath("$.activeKeys").value(2))
                .andExpect(jsonPath("$.webhooks").value(3))
                .andExpect(jsonPath("$.deliveredPct").value(99.2));
        mvc.perform(admin(get("/api/v1/integrations/connections/c1/mapping")))
                .andExpect(jsonPath("$.columns[0].field").value("externalSku"))
                .andExpect(jsonPath("$.columns[1].rule").isEmpty())
                .andExpect(jsonPath("$.match.coveragePct").value(98.6))
                .andExpect(jsonPath("$.savedAt").isEmpty());
        mvc.perform(admin(put("/api/v1/integrations/connections/c1/mapping")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"connectionId\":\"c1\",\"fileName\":\"oferty.csv\",\"separator\":\";\",\"encoding\":\"UTF-8\","
                                + "\"rows\":1248,\"columns\":[{\"column\":\"sku\",\"field\":\"externalSku\",\"rule\":\"single\",\"example\":\"A\"}],"
                                + "\"match\":{\"matched\":0,\"newOffers\":0,\"missingGtin\":0,\"coveragePct\":0},\"savedAt\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.savedAt").value("2026-11-22T07:14:00Z"));
    }

    private static ImportJob job(String status) {
        return new ImportJob("2211", "c1", "ERP Comarch Optima", "oferty.csv", "OFFERS", AT, status, 1248, 3, 1231,
                0, 14, 100, false, "imp-1",
                List.of(new ImportRowIssue(17, "ON-4502", "GTIN_NOT_FOUND", "ean", "m", "h", "d", "f",
                        List.of(new IssueValue("sku", "ON-4502")))), null, "corr-1");
    }

    @Test
    void importsShapesAndAcceptedStatus() throws Exception {
        when(imports.list(null, null)).thenReturn(List.of(job("COMPLETED_WITH_ERRORS")));
        when(imports.get("2211")).thenReturn(job("COMPLETED_WITH_ERRORS"));
        when(imports.start(any())).thenReturn(new ImportService.StartResult(job("RECEIVED"), true));
        mvc.perform(admin(get("/api/v1/imports")))
                .andExpect(jsonPath("$[0].id").value("2211"))
                .andExpect(jsonPath("$[0].errorCount").value(14));
        mvc.perform(admin(get("/api/v1/imports/2211")))
                .andExpect(jsonPath("$.issues[0].values[0].column").value("sku"))
                .andExpect(jsonPath("$.failureMessage").isEmpty())
                .andExpect(jsonPath("$.dryRun").value(false));
        mvc.perform(admin(post("/api/v1/imports")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"connectionId\":\"c1\",\"kind\":\"OFFERS\",\"fileName\":\"o.csv\",\"sizeBytes\":10,"
                                + "\"idempotencyKey\":\"k1\",\"dryRun\":false,\"content\":\"sku\\nA\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RECEIVED"));
    }

    @Test
    void warehouseSupervisorMayReadAndListJobsButNotStartImports() throws Exception {
        when(imports.get("2211")).thenReturn(job("COMPLETED"));
        mvc.perform(as(get("/api/v1/imports/2211"), "WAREHOUSE_SUPERVISOR")).andExpect(status().isOk());
        mvc.perform(as(get("/api/v1/imports"), "WAREHOUSE_SUPERVISOR")).andExpect(status().isOk());
        mvc.perform(as(get("/api/v1/imports"), "PURCHASER")).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/imports"), "WAREHOUSE_OPERATOR")).andExpect(status().isForbidden());
        mvc.perform(as(post("/api/v1/imports"), "WAREHOUSE_SUPERVISOR").contentType(MediaType.APPLICATION_JSON)
                .content("{\"connectionId\":\"c1\",\"kind\":\"OFFERS\",\"fileName\":\"o.csv\",\"sizeBytes\":10,"
                        + "\"idempotencyKey\":\"k1\",\"dryRun\":false,\"content\":\"sku\\nA\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/imports/2211"), "PURCHASER")).andExpect(status().isForbidden());
    }

    @Test
    void webhookShapesAndSsrfError() throws Exception {
        Webhook w = new Webhook("w1", "https://erp.example.com/h", List.of("order.status_changed"), "ACTIVE", null, null,
                "whsec_••••3f9a", "erp.example.com");
        when(webhooks.list()).thenReturn(List.of(w));
        when(webhooks.create(any())).thenThrow(new ValidationException(SsrfGuard.CODE, "private"));
        when(webhooks.test(any(), eq("rfq.awarded"))).thenReturn(new WebhookTestResult(false, 503, 120, "{}"));
        when(webhooks.rotate(any())).thenReturn(new RotatedSecret("whsec_new"));
        when(webhooks.deliveries(null)).thenReturn(List.of(new WebhookDelivery("d1", "w1", AT, "rfq.awarded",
                "https://erp.example.com/h", 503, 3, 8, null, "RETRYING", AT)));
        UUID id = UUID.randomUUID();

        mvc.perform(admin(get("/api/v1/webhooks")))
                .andExpect(jsonPath("$[0].secretMask").value("whsec_••••3f9a"))
                .andExpect(jsonPath("$[0].lastCode").isEmpty());
        mvc.perform(admin(post("/api/v1/webhooks")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://10.0.0.5/x\",\"events\":[\"order.status_changed\"]}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("WEBHOOK_URL_FORBIDDEN"));
        mvc.perform(admin(post("/api/v1/webhooks")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://erp.example.com\",\"events\":[\"order.created\"]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(admin(post("/api/v1/webhooks/" + id + "/test")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"event\":\"rfq.awarded\"}"))
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.code").value(503));
        mvc.perform(admin(post("/api/v1/webhooks/" + id + "/secret/rotate")))
                .andExpect(jsonPath("$.secret").value("whsec_new"));
        mvc.perform(admin(get("/api/v1/webhooks/deliveries")))
                .andExpect(jsonPath("$[0].maxAttempts").value(8))
                .andExpect(jsonPath("$[0].durationMs").isEmpty())
                .andExpect(jsonPath("$[0].nextAttemptAt").value("2026-11-22T07:14:00Z"));
    }

    @Test
    void exportsShapes() throws Exception {
        when(exports.list()).thenReturn(List.of(new ExportJob("e1", "faktury_2026-10.xlsx", "INVOICES", "10.2026", AT,
                84, "READY")));
        mvc.perform(admin(get("/api/v1/exports")))
                .andExpect(jsonPath("$[0].period").value("10.2026"))
                .andExpect(jsonPath("$[0].sizeKb").value(84))
                .andExpect(jsonPath("$[0].status").value("READY"));
        mvc.perform(admin(post("/api/v1/exports")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"INVOICES\",\"period\":\"2026-13\",\"format\":\"CSV\"}"))
                .andExpect(status().isBadRequest());
    }
}
