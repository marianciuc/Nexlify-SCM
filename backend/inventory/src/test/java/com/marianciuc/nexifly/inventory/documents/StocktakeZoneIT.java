package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;

import com.marianciuc.nexifly.inventory.location.LocationItBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Stocktake scope by zone: a zone UUID or the legacy {@code {WH}-{zone code}} id. */
class StocktakeZoneIT extends LocationItBase {

    String zoneA;

    @BeforeEach
    void stock() throws Exception {
        newCompany(true);
        UUID p = product("ZN-1");
        receive(p, "A1", 5, "A-01");
        receive(p, "A2", 6, "A-02");
        receive(p, "B1", 7, "B-01");
        zoneA = byCode(zones(), "A").get("id").asString();
    }

    JsonNode start(String zoneId) throws Exception {
        String zone = zoneId == null ? "null" : "\"" + zoneId + "\"";
        return call(owner(post("/api/v1/inventory/stocktakes")).content(
                "{\"warehouseCode\":\"%s\",\"zoneId\":%s,\"blind\":true,\"counterName\":\"Ewa\"}".formatted(whCode, zone)),
                status().isOk());
    }

    List<String> batchNos(JsonNode sheet) {
        return StreamSupport.stream(sheet.get("lines").spliterator(), false).map(l -> l.get("batchNo").asString())
                .sorted().toList();
    }

    @Test
    void stocktakeByZoneUuidAndByLegacyId() throws Exception {
        JsonNode byUuid = start(zoneA);
        JsonNode legacy = start(whCode + "-A");
        assertThat(batchNos(byUuid)).containsExactly("A1", "A2");
        assertThat(batchNos(legacy)).containsExactly("A1", "A2");
        assertThat(byUuid.get("zoneId").asString()).isEqualTo(zoneA);
        assertThat(legacy.get("zoneId").asString()).isEqualTo(whCode + "-A");
        assertThat(byUuid.get("lines").get(0).get("location").asString()).startsWith("A-0");
        assertThat(batchNos(start(null))).containsExactly("A1", "A2", "B1");
    }

    @Test
    void legacyIdOfAZoneWithoutLocationsGivesAnEmptySheet() throws Exception {
        assertThat(start(whCode + "-Q").get("lines")).isEmpty();
    }

    @Test
    void stocktakeZoneOfAnotherWarehouseIs422() throws Exception {
        UUID foreign = UUID.randomUUID();
        plan(foreign, true);
        UUID foreignWh = warehouse(foreign, "O" + foreign.toString().substring(0, 6).toUpperCase());
        String foreignZone = call(of(foreign, get("/api/v1/inventory/warehouses/{id}/zones", foreignWh)), status().isOk())
                .get(0).get("id").asString();
        for (String bad : List.of(foreignZone, UUID.randomUUID().toString(), "OTHER-A", "-", whCode + "-")) {
            mvc.perform(owner(post("/api/v1/inventory/stocktakes")).content(
                            "{\"warehouseCode\":\"%s\",\"zoneId\":\"%s\"}".formatted(whCode, bad)))
                    .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("STOCKTAKE_INVALID"));
        }
    }
}
