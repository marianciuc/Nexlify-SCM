package com.marianciuc.nexifly.inventory.location;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/** I5: who may put a batch away ({@code Roles.BATCH_MOVE}) - the operator who received it, not the sales side. */
class BatchMoveRolesIT extends LocationItBase {

    @Test
    void operatorMovesABatchButSalesManagerAndFinanceDoNot() throws Exception {
        newCompany(true);
        UUID id = receive(product("MV-1"), "B1", 5, null);
        String target = location("E-01", zone("E", "Strefa E", "STORAGE"));
        String url = "/api/v1/inventory/batches/" + id + "/move";
        String body = "{\"locationId\":\"" + target + "\"}";
        for (String role : new String[] {"SALES_MANAGER", "COMPANY_FINANCE", "PURCHASER"}) {
            mvc.perform(as(post(url), company, role, "").content(body)).andExpect(status().isForbidden());
        }
        mvc.perform(as(post(url), company, "WAREHOUSE_OPERATOR", "").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.location").value("E-01"));
    }

    private String zone(String code, String name, String kind) throws Exception {
        JsonNode z = call(owner(post("/api/v1/inventory/warehouses/" + whId + "/zones")).content(
                "{\"code\":\"%s\",\"name\":\"%s\",\"kind\":\"%s\"}".formatted(code, name, kind)), status().isCreated());
        return z.get("id").asString();
    }

    private String location(String code, String zoneId) throws Exception {
        JsonNode l = call(owner(post("/api/v1/inventory/warehouses/" + whId + "/locations")).content(
                "{\"code\":\"%s\",\"zoneId\":\"%s\"}".formatted(code, zoneId)), status().isCreated());
        return l.get("id").asString();
    }
}
