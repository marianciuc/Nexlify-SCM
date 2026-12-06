package com.marianciuc.nexifly.integration.opening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyTimeAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.integration.config.SecurityConfig;
import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedFile;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.ApplyResult;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.Issue;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.Report;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Role guard, status mapping (200 / 422 with the report body) and the template of the opening-stock endpoints. */
@WebMvcTest(controllers = OpeningStockController.class)
@Import(SecurityConfig.class)
@ImportAutoConfiguration({NexlifyWebAutoConfiguration.class, TestJwtDecoderAutoConfiguration.class,
        NexlifyJwtAutoConfiguration.class, NexlifySecurityAutoConfiguration.class, NexlifyTimeAutoConfiguration.class})
class OpeningStockControllerWebTest {

    private static final String TENANT = "00000000-0000-0000-0000-000000000020";
    private static final String BODY = "{\"fileName\":\"a.csv\",\"content\":\"sku;name\\nA;B\\n\",\"idempotencyKey\":\"k-1\"}";
    private static final Report OK = new Report(true, 1, 0, 0, List.of("PW/MAG-1/2026/12/1"), List.of(), false);
    private static final Report BAD = new Report(false, 1, 0, 1, List.of(),
            List.of(new Issue(2, "quantity", "INVALID_NUMBER", "Ilość musi być liczbą całkowitą")), false);

    @Autowired
    MockMvc mvc;
    @MockitoBean
    OpeningStockService service;

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String roles) {
        return b.header(HttpHeaders.AUTHORIZATION, TestJwts.bearer("00000000-0000-0000-0000-0000000000aa", TENANT, roles, "SELL"))
                .contentType(MediaType.APPLICATION_JSON);
    }

    @Test
    void salesManagerIs403AndAnonymousIs401() throws Exception {
        for (String path : List.of("/validate", "/apply")) {
            mvc.perform(as(post("/api/v1/imports/opening-stock" + path), "SALES_MANAGER").content(BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/imports/opening-stock" + path).contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(as(get("/api/v1/imports/opening-stock/template"), "WAREHOUSE_OPERATOR"))
                .andExpect(status().isForbidden());
    }

    @Test
    void validReportIs200AndInvalidIs422WithTheReportBody() throws Exception {
        when(service.validate(any())).thenReturn(OK, BAD);
        mvc.perform(as(post("/api/v1/imports/opening-stock/validate"), "COMPANY_ADMIN").content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.documentNumbers[0]").value("PW/MAG-1/2026/12/1"));
        mvc.perform(as(post("/api/v1/imports/opening-stock/validate"), "WAREHOUSE_SUPERVISOR").content(BODY))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.issues[0].column").value("quantity"))
                .andExpect(jsonPath("$.issues[0].code").value("INVALID_NUMBER"));
    }

    @Test
    void applyReturnsTheJobOrTheReport() throws Exception {
        when(service.apply(any(), eq("hdr"))).thenReturn(
                new ApplyResult("3100", "a.csv", "COMPLETED", Instant.parse("2026-12-06T10:00:00Z"), OK),
                new ApplyResult(null, "a.csv", "REJECTED", null, BAD));
        mvc.perform(as(post("/api/v1/imports/opening-stock/apply"), "COMPANY_ADMIN").header("Idempotency-Key", "hdr")
                        .content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value("3100"))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.report.valid").value(true));
        mvc.perform(as(post("/api/v1/imports/opening-stock/apply"), "COMPANY_ADMIN").header("Idempotency-Key", "hdr")
                        .content(BODY))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.jobId").doesNotExist());
    }

    @Test
    void tooLongFileNameIs400() throws Exception {
        mvc.perform(as(post("/api/v1/imports/opening-stock/validate"), "COMPANY_ADMIN")
                        .content("{\"fileName\":\"" + "x".repeat(300) + "\",\"content\":\"sku\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void templateHasAllTwelveColumns() throws Exception {
        String csv = new String(mvc.perform(as(get("/api/v1/imports/opening-stock/template?format=csv"), "COMPANY_ADMIN"))
                        .andExpect(status().isOk())
                        .andExpect(content().contentTypeCompatibleWith("text/csv"))
                        .andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        String header = csv.replace("﻿", "").lines().findFirst().orElseThrow();
        assertThat(header).isEqualTo("sku;name;gtin;unit;vat;group;warehouse;location;quantity;unit_cost;batch_no;expiry");
        assertThat(csv.lines().count()).isEqualTo(2);

        byte[] xlsx = mvc.perform(as(get("/api/v1/imports/opening-stock/template?format=xlsx"), "WAREHOUSE_SUPERVISOR"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(OpeningStockController.XLSX))
                .andReturn().getResponse().getContentAsByteArray();
        ParsedFile file = XlsxReader.read(xlsx);
        assertThat(file.headers()).hasSize(12).containsExactlyElementsOf(OpeningStockTemplate.COLUMNS);
        assertThat(file.rows()).hasSize(1);

        mvc.perform(as(get("/api/v1/imports/opening-stock/template?format=pdf"), "COMPANY_ADMIN"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get("/api/v1/imports/opening-stock/template"), "COMPANY_ADMIN")).andExpect(status().isOk());
    }
}
