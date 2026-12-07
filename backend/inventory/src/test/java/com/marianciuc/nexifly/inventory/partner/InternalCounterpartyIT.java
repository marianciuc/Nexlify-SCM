package com.marianciuc.nexifly.inventory.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** {@code GET /api/v1/internal/inventory/counterparties/{companyId}/{counterpartyId}} (billing, system identity). */
class InternalCounterpartyIT extends IntegrationTestBase {

    private static final String URL = "/api/v1/internal/inventory/counterparties/{companyId}/{id}";

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper json;

    UUID company;
    String id;

    @BeforeEach
    void fresh() throws Exception {
        company = UUID.randomUUID();
        id = create("{\"name\":\"Hurt Sp. z o.o.\",\"shortName\":\"Hurt\",\"nip\":\"5260250995\","
                + "\"street\":\"ul. Długa 5\",\"postalCode\":\"80-001\",\"city\":\"Gdańsk\",\"country\":\"PL\","
                + "\"isCustomer\":true,\"isSupplier\":false,\"paymentTermDays\":21}");
    }

    String create(String body) throws Exception {
        String res = mvc.perform(as(MockMvcRequestBuilders.post("/api/v1/inventory/counterparties"), company,
                "COMPANY_ADMIN", "").content(body)).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    ResultActions system(UUID forCompany, String counterparty) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(URL, forCompany, counterparty)
                .header("Authorization", TestJwts.system()).accept(MediaType.APPLICATION_JSON));
    }

    @Test
    void systemCallerGetsTheRow() throws Exception {
        String res = system(company, id).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        JsonNode n = json.readTree(res);
        assertThat(n.propertyNames()).containsExactlyInAnyOrderElementsOf(Set.of("id", "name", "shortName", "nip",
                "street", "postalCode", "city", "country", "isCustomer", "isSupplier", "status", "paymentTermDays"));
        assertThat(n.get("id").asString()).isEqualTo(id);
        assertThat(n.get("name").asString()).isEqualTo("Hurt Sp. z o.o.");
        assertThat(n.get("shortName").asString()).isEqualTo("Hurt");
        assertThat(n.get("nip").asString()).isEqualTo("5260250995");
        assertThat(n.get("street").asString()).isEqualTo("ul. Długa 5");
        assertThat(n.get("postalCode").asString()).isEqualTo("80-001");
        assertThat(n.get("city").asString()).isEqualTo("Gdańsk");
        assertThat(n.get("country").asString()).isEqualTo("PL");
        assertThat(n.get("isCustomer").asBoolean()).isTrue();
        assertThat(n.get("isSupplier").asBoolean()).isFalse();
        assertThat(n.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(n.get("paymentTermDays").asInt()).isEqualTo(21);
    }

    @Test
    void archivedCounterpartyIsServed() throws Exception {
        jdbc.update("UPDATE counterparties SET status = 'ARCHIVED' WHERE id = ?::uuid", id);

        system(company, id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ARCHIVED"));
    }

    @Test
    void foreignCompanyIs404() throws Exception {
        system(UUID.randomUUID(), id).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_NOT_FOUND"))
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .doesNotContain("Hurt").doesNotContain("5260250995"));
    }

    @Test
    void userTokenIs403() throws Exception {
        mvc.perform(as(MockMvcRequestBuilders.get(URL, company, id), company, "COMPANY_ADMIN", "SELL"))
                .andExpect(status().isForbidden());
    }
}
