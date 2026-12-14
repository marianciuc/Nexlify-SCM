package com.marianciuc.nexifly.inventory.documents;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.location.LocationItBase;
import tools.jackson.databind.JsonNode;

/** Helpers of the stocktake integration tests: sheet, counts, posting and the INW document. */
abstract class StocktakeItBase extends LocationItBase {

    JsonNode start() throws Exception {
        return call(owner(post("/api/v1/inventory/stocktakes")).content(
                "{\"warehouseCode\":\"%s\",\"blind\":true,\"counterName\":\"Ewa\"}".formatted(whCode)), status().isOk());
    }

    static String lineId(JsonNode sheet, String batchNo) {
        return StreamSupport.stream(sheet.get("lines").spliterator(), false)
                .filter(l -> l.get("batchNo").asString().equals(batchNo)).findFirst()
                .orElseThrow(() -> new AssertionError("no line " + batchNo + " in " + sheet)).get("id").asString();
    }

    JsonNode counts(String stocktakeId, Map<String, Integer> counts) throws Exception {
        return call(owner(put("/api/v1/inventory/stocktakes/{id}/counts", stocktakeId))
                .content(JsonText.write(Map.of("counts", counts))), status().isOk());
    }

    JsonNode postStocktake(String stocktakeId) throws Exception {
        return call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
    }

    JsonNode inwOf(String stocktakeId) throws Exception {
        UUID doc = jdbc.queryForObject("SELECT document_id FROM stocktakes WHERE id = ?::uuid", UUID.class, stocktakeId);
        return call(owner(get("/api/v1/inventory/documents/{id}", doc)), status().isOk());
    }

    UUID defaultLocation() {
        return jdbc.queryForObject("SELECT id FROM warehouse_locations WHERE warehouse_id = ? AND is_default", UUID.class,
                whId);
    }

    static Map<String, Object> addBody(UUID product, UUID location, int counted) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("productId", product.toString());
        body.put("locationId", location.toString());
        body.put("counted", counted);
        return body;
    }

    JsonNode addLine(String stocktakeId, UUID product, UUID location, int counted,
                     org.springframework.test.web.servlet.ResultMatcher expected) throws Exception {
        return call(owner(post("/api/v1/inventory/stocktakes/{id}/lines", stocktakeId))
                .content(JsonText.write(addBody(product, location, counted))), expected);
    }
}
