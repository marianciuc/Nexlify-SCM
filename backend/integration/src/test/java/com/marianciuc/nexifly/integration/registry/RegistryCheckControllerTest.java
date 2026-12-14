package com.marianciuc.nexifly.integration.registry;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyTimeAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.integration.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Role guard (svc-users = SYSTEM_INTERNAL only), validation and shapes of the registry ACL endpoints. */
@WebMvcTest(controllers = RegistryCheckController.class)
@Import(SecurityConfig.class)
@ImportAutoConfiguration({NexlifyWebAutoConfiguration.class, TestJwtDecoderAutoConfiguration.class,
        NexlifyJwtAutoConfiguration.class, NexlifySecurityAutoConfiguration.class, NexlifyTimeAutoConfiguration.class})
class RegistryCheckControllerTest {

    private static final String CASE = "30000000-0000-0000-0000-000000000020";
    private static final String BODY = """
            {"caseId":"%s","companyId":"00000000-0000-0000-0000-000000000020","nip":"7122903451",
             "iban":"PL84101010230000261395123456","euTrade":false}""".formatted(CASE);

    @Autowired
    MockMvc mvc;
    @MockitoBean
    RegistryCheckService service;

    @Test
    void systemCallerStartsACheckAnd202CarriesTheCheckId() throws Exception {
        RegistryCheckEn c = new RegistryCheckEn();
        c.setId(UUID.fromString("40000000-0000-0000-0000-000000000001"));
        c.setCaseId(UUID.fromString(CASE));
        c.setStatus("RUNNING");
        when(service.request(any())).thenReturn(c);
        mvc.perform(post("/api/v1/integration/registry-checks").header("Authorization", TestJwts.system())
                        .header("Idempotency-Key", CASE).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.checkId").value("40000000-0000-0000-0000-000000000001"))
                .andExpect(jsonPath("$.caseId").value(CASE))
                .andExpect(jsonPath("$.status").value("RUNNING"));
    }

    @Test
    void usersAndOfficersCannotStartChecksAndBadNipIs400() throws Exception {
        mvc.perform(post("/api/v1/integration/registry-checks")
                        .header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(),
                                "00000000-0000-0000-0000-000000000001", "VERIFICATION_OFFICER", "PLATFORM"))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/integration/registry-checks").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/integration/registry-checks").header("Authorization", TestJwts.system())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY.replace("7122903451", "71229")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void officerReadsTheNormalizedResults() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.get(id)).thenReturn(new RegistryCheckDtos.CheckView(id, UUID.fromString(CASE), UUID.randomUUID(),
                "VERIFICATION", "COMPLETED", "MOCK", Instant.parse("2026-11-26T10:00:00Z"), Instant.parse("2026-11-26T10:00:01Z"),
                List.of(RegistryResult.found(RegistryName.VAT_WHITELIST, "MOCK", Instant.parse("2026-11-26T10:00:01Z"),
                        RegistryRecord.builder().statusVat("Czynny").ibanAssigned(true).build()))));
        mvc.perform(get("/api/v1/integration/registry-checks/" + id)
                        .header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(),
                                "00000000-0000-0000-0000-000000000001", "VERIFICATION_OFFICER", "PLATFORM")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("MOCK"))
                .andExpect(jsonPath("$.results[0].registry").value("VAT_WHITELIST"))
                .andExpect(jsonPath("$.results[0].status").value("FOUND"))
                .andExpect(jsonPath("$.results[0].record.statusVat").value("Czynny"))
                .andExpect(jsonPath("$.results[0].record.ibanAssigned").value(true));
    }
}
