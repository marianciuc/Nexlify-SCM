package com.marianciuc.nexifly.inventory.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.JsonText;

import tools.jackson.databind.JsonNode;

/** R1: the actor of a movement is the poster of ITS document, never of another document with the same number. */
class MovementActorIT extends LocationItBase {

    static final UUID OTHER_USER = UUID.fromString("00000000-0000-0000-0000-0000000000bb");

    MockHttpServletRequestBuilder byOther(MockHttpServletRequestBuilder b) {
        return b.header("Authorization", TestJwts.bearer(OTHER_USER.toString(), company.toString(),
                        "WAREHOUSE_SUPERVISOR", "")).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .accept(org.springframework.http.MediaType.APPLICATION_JSON);
    }

    Map<String, Object> doc(String type, String wh, UUID product, String batch, int qty, Map<String, Object> extra) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("id", "l1");
        line.put("productId", product.toString());
        line.put("batchNo", batch);
        line.put("quantity", qty);
        line.put("price", "0");
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("type", type);
        d.put("warehouseCode", wh);
        d.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        d.put("lines", List.of(line));
        d.put("costs", List.of());
        d.putAll(extra);
        return d;
    }

    JsonNode movements(UUID product) throws Exception {
        return call(owner(get("/api/v1/inventory/products/{id}/movements", product).param("size", "200")),
                status().isOk()).get("content");
    }

    List<JsonNode> rows(UUID product, String type, String number) throws Exception {
        List<JsonNode> out = new ArrayList<>();
        for (JsonNode r : movements(product)) {
            if (type.equals(r.get("documentType").asString())
                    && (number == null || number.equals(r.get("documentNumber").asString()))) {
                out.add(r);
            }
        }
        return out;
    }

    @Test
    void transferAndManualMmWithTheSameNumberKeepTheirOwnActors() throws Exception {
        newCompany(true);
        String other = "T" + company.toString().substring(0, 6).toUpperCase();
        warehouse(company, other);
        UUID p = product("ACT-1");
        receive(p, "A-1", 30, null); // PZ in whCode, posted by USER
        String user = USER.toString();

        // an inter-warehouse transfer first: its movements are numbered MM/<from>/<period>/0001
        String needed = LocalDate.now(NexlifyTime.ZONE).plusDays(5).toString();
        JsonNode t = call(owner(post("/api/v1/inventory/transfers")).content(JsonText.write(Map.of("from", whCode,
                "to", other, "offerId", p.toString(), "quantity", 5, "neededBy", needed))), status().isOk());
        String tid = t.get("id").asString();
        call(owner(post("/api/v1/inventory/transfers/{id}/dispatch", tid)).content("{}"), status().isOk());
        call(owner(post("/api/v1/inventory/transfers/{id}/receive", tid)).content("{}"), status().isOk());

        // a manual MM from the same warehouse gets the same number from the document counter
        JsonNode mm = call(owner(post("/api/v1/inventory/documents")).content(JsonText.write(
                doc("MM", whCode, p, "A-1", 3, Map.of("targetWarehouseCode", other, "transport", "OWN")))),
                status().isOk());
        String number = mm.get("number").asString();

        List<JsonNode> same = rows(p, "MM", number);
        assertThat(same).as("transfer rows and manual MM rows share the number").hasSize(3);
        for (JsonNode r : same) {
            int q = Math.abs(r.get("quantity").asInt());
            if (q == 5) {
                assertThat(r.has("actor") && !r.get("actor").isNull()).as("transfer row %s", r).isFalse();
            } else {
                assertThat(q).isEqualTo(3);
                assertThat(r.get("actor").asString()).isEqualTo(user);
            }
        }
    }

    @Test
    void documentRowsKeepTheirPosterAndStornoRowsTheStornoPoster() throws Exception {
        newCompany(true);
        UUID p = product("ACT-2");
        receive(p, "B-1", 40, null);
        JsonNode wz = call(owner(post("/api/v1/inventory/documents")).content(JsonText.write(
                doc("WZ", whCode, p, "B-1", 2, Map.of()))), status().isOk());
        JsonNode rw = call(owner(post("/api/v1/inventory/documents")).content(JsonText.write(
                doc("RW", whCode, p, "B-1", 4, Map.of("reason", "DAMAGE")))), status().isOk());
        JsonNode pw = call(owner(post("/api/v1/inventory/documents")).content(JsonText.write(
                doc("PW", whCode, p, "B-2", 6, Map.of("reason", "OTHER")))), status().isOk());
        for (JsonNode d : List.of(wz, rw, pw)) {
            List<JsonNode> r = rows(p, d.get("type").asString(), d.get("number").asString());
            assertThat(r).hasSize(1);
            assertThat(r.get(0).get("actor").asString()).isEqualTo(USER.toString());
        }
        // another user reverses the RW: the storno rows (same number, new instant) name that user
        call(byOther(post("/api/v1/inventory/documents/{id}/cancel", rw.get("id").asString()))
                .content("{\"reason\":\"pomyłka\"}"), status().isNoContent());
        List<JsonNode> rwRows = rows(p, "RW", rw.get("number").asString());
        assertThat(rwRows).hasSize(2);
        for (JsonNode r : rwRows) {
            String expected = r.get("quantity").asInt() < 0 ? USER.toString() : OTHER_USER.toString();
            assertThat(r.get("actor").asString()).isEqualTo(expected);
        }
    }
}
