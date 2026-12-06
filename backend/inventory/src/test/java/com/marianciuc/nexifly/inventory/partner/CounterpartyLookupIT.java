package com.marianciuc.nexifly.inventory.partner;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.partner.RegistryDtos.RegistryLookupResult;

/** {@code GET /counterparties/lookup} with the registry client replaced by a stub (no real call). */
class CounterpartyLookupIT extends IntegrationTestBase {

    static final String URL = "/api/v1/inventory/counterparties";
    static final String KNOWN = "7122903451";

    static final class StubRegistry implements RegistryLookupClient {
        volatile RegistryLookupResult answer;

        @Override
        public RegistryLookupResult lookup(String nip) {
            return answer;
        }
    }

    @TestConfiguration
    static class StubConfig {
        @Bean
        @Primary
        StubRegistry stubRegistry() {
            return new StubRegistry();
        }
    }

    @Autowired
    StubRegistry registry;

    UUID company;

    @BeforeEach
    void fresh() {
        company = UUID.randomUUID();
        registry.answer = new RegistryLookupResult("FOUND", "MOCK", "Agro-Pol", "ul. Polna 1", "61-001", "Poznan",
                "123456785", "0000123456", "Czynny", null);
    }

    MockHttpServletRequestBuilder admin(UUID c, MockHttpServletRequestBuilder b) {
        return as(b, c, "COMPANY_ADMIN", "");
    }

    @Test
    void lookupMarksExistingCounterpartyOfSameCompanyOnly() throws Exception {
        String res = mvc.perform(admin(company, post(URL)).content(
                        "{\"name\":\"Mój\",\"nip\":\"" + KNOWN + "\",\"isCustomer\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = com.marianciuc.nexifly.inventory.common.JsonText.mapper().readTree(res).get("id").asString();

        mvc.perform(admin(company, get(URL + "/lookup?nip=PL 712-290-34-51")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("FOUND"))
                .andExpect(jsonPath("$.warning").doesNotExist())
                .andExpect(jsonPath("$.mode").value("MOCK"))
                .andExpect(jsonPath("$.name").value("Agro-Pol"))
                .andExpect(jsonPath("$.city").value("Poznan"))
                .andExpect(jsonPath("$.vatStatus").value("Czynny"))
                .andExpect(jsonPath("$.alreadyInDirectory").value(true))
                .andExpect(jsonPath("$.existingCounterpartyId").value(id));

        mvc.perform(admin(UUID.randomUUID(), get(URL + "/lookup?nip=" + KNOWN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyInDirectory").value(false))
                .andExpect(jsonPath("$.existingCounterpartyId").doesNotExist());
    }

    @Test
    void unavailableRegistryIs200WithWarning() throws Exception {
        registry.answer = RegistryLookupResult.unavailable();

        mvc.perform(admin(company, get(URL + "/lookup?nip=" + KNOWN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.warning").value("REGISTRY_UNAVAILABLE"))
                .andExpect(jsonPath("$.alreadyInDirectory").value(false));
    }

    @Test
    void inactiveEntityWarningIsPassedThrough() throws Exception {
        registry.answer = new RegistryLookupResult("FOUND", "MOCK", "Zamknieta", null, null, null, null, null, null,
                "ENTITY_INACTIVE");

        mvc.perform(admin(company, get(URL + "/lookup?nip=" + KNOWN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("FOUND"))
                .andExpect(jsonPath("$.warning").value("ENTITY_INACTIVE"));
    }

    @Test
    void invalidNipIs422() throws Exception {
        mvc.perform(admin(company, get(URL + "/lookup?nip=1234567890")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_NIP_INVALID"));
        mvc.perform(admin(company, get(URL + "/lookup")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_NIP_INVALID"));
    }

    @Test
    void operatorIs403() throws Exception {
        mvc.perform(as(get(URL + "/lookup?nip=" + KNOWN), company, "WAREHOUSE_OPERATOR", ""))
                .andExpect(status().isForbidden());
    }
}
