package com.marianciuc.nexifly.inventory.trade.purchase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.marianciuc.nexifly.commons.test.TestJwts;

import tools.jackson.databind.JsonNode;

/** {@code GET /api/v1/internal/inventory/purchase-orders/{companyId}/{orderId}/ref} (billing, system identity). */
class PurchaseOrderRefIT extends PurchaseOrderItBase {

    private static final String URL = "/api/v1/internal/inventory/purchase-orders/{companyId}/{id}/ref";

    ResultActions system(UUID forCompany, String order) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(URL, forCompany, order)
                .header("Authorization", TestJwts.system()).accept(MediaType.APPLICATION_JSON));
    }

    @Test
    void systemCallerGetsRef() throws Exception {
        String order = draft(line(product("REF-1"), 4, "10.00"));

        String res = system(company, order).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        JsonNode n = json.readTree(res);
        assertThat(n.propertyNames()).containsExactlyInAnyOrderElementsOf(
                Set.of("id", "number", "counterpartyId", "status", "totalGross"));
        assertThat(n.get("id").asString()).isEqualTo(order);
        assertThat(n.get("counterpartyId").asString()).isEqualTo(supplier);
        assertThat(n.get("status").asString()).isEqualTo("DRAFT");
        assertThat(n.get("totalGross").isNumber()).isTrue();
        assertThat(n.get("totalGross").decimalValue()).isPositive();
    }

    @Test
    void foreignCompanyIs404() throws Exception {
        String order = draft(line(product("REF-2"), 1, "10.00"));

        system(UUID.randomUUID(), order).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_NOT_FOUND"));
    }

    @Test
    void userTokenIs403() throws Exception {
        String order = draft(line(product("REF-3"), 1, "10.00"));

        mvc.perform(as(MockMvcRequestBuilders.get(URL, company, order), company, "COMPANY_ADMIN", "SELL"))
                .andExpect(status().isForbidden());
    }
}
