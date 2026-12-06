package com.marianciuc.nexifly.inventory.mixup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import com.marianciuc.nexifly.inventory.location.LocationItBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Mix-up hints from a stocktake: shortage of X + surplus of the similar Y. */
class StocktakeMixupIT extends LocationItBase {

    UUID x;
    UUID y;
    String stocktakeId;
    String lineX;
    String lineY;

    @BeforeEach
    void stock() throws Exception {
        newCompany(true);
        x = product("MX-1");
        y = product("MX-2");
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm brąz', group_name = 'Taśmy' WHERE id = ?", x);
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm przezr.', group_name = 'Taśmy' WHERE id = ?", y);
        receive(x, "BX", 10, "A-01");
        receive(y, "BY", 3, "A-02");
        jdbc.update("UPDATE batches SET unit_cost = 2.0000 WHERE offer_id = ?", x);
        jdbc.update("UPDATE batches SET unit_cost = 3.5000 WHERE offer_id = ?", y);
        JsonNode sheet = call(owner(post("/api/v1/inventory/stocktakes")).content(
                "{\"warehouseCode\":\"%s\",\"blind\":true,\"counterName\":\"Ewa\"}".formatted(whCode)), status().isOk());
        stocktakeId = sheet.get("id").asString();
        lineX = lineId(sheet, "BX");
        lineY = lineId(sheet, "BY");
    }

    static String lineId(JsonNode sheet, String batchNo) {
        return StreamSupport.stream(sheet.get("lines").spliterator(), false)
                .filter(l -> l.get("batchNo").asString().equals(batchNo)).findFirst().orElseThrow().get("id").asString();
    }

    void count(int countedX, int countedY) throws Exception {
        call(owner(put("/api/v1/inventory/stocktakes/{id}/counts", stocktakeId)).content(
                "{\"counts\":{\"%s\":%d,\"%s\":%d}}".formatted(lineX, countedX, lineY, countedY)), status().isOk());
    }

    JsonNode hints() throws Exception {
        return call(owner(get("/api/v1/inventory/stocktakes/{id}/mixup-hints", stocktakeId)), status().isOk());
    }

    int onHand(UUID product) {
        return jdbc.queryForObject("SELECT sum(on_hand) FROM batches WHERE offer_id = ?", Integer.class, product);
    }

    @Test
    void pairFoundForShortageXSurplusY() throws Exception {
        count(6, 8); // X -4, Y +5
        JsonNode list = hints();
        assertThat(list).hasSize(1);
        JsonNode h = list.get(0);
        assertThat(h.get("status").asString()).isEqualTo("NEW");
        assertThat(h.get("source").asString()).isEqualTo("STOCKTAKE");
        assertThat(h.get("shortageProductId").asString()).isEqualTo(x.toString());
        assertThat(h.get("surplusProductId").asString()).isEqualTo(y.toString());
        assertThat(h.get("shortageQty").asInt()).isEqualTo(4);
        assertThat(h.get("surplusQty").asInt()).isEqualTo(5);
        assertThat(h.get("valueDiff").asString()).isEqualTo("6.00"); // 4 x (3.50 - 2.00)
        assertThat(h.get("score").asDouble()).isGreaterThanOrEqualTo(0.5);
        assertThat(h.get("stocktakeId").asString()).isEqualTo(stocktakeId);
        assertThat(h.get("shortageProductName").asString()).isEqualTo("Taśma pakowa 48mm brąz");
        assertThat(hints()).hasSize(1); // building again adds nothing
    }

    @Test
    void noPairWhenQuantitiesIncomparable() throws Exception {
        jdbc.update("UPDATE stocktake_lines SET expected = 3 WHERE id = ?::uuid", lineX);
        count(2, 43); // X -1, Y +40
        assertThat(hints()).isEmpty();
    }

    @Test
    void noPairForUnrelatedProducts() throws Exception {
        jdbc.update("UPDATE products SET name = 'Rękawice nitrylowe', group_name = 'Rękawice' WHERE id = ?", y);
        count(6, 8);
        assertThat(hints()).isEmpty();
    }

    @Test
    void dismissedPairIsNotOfferedAgainInSameStocktake() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        JsonNode dismissed = call(owner(post("/api/v1/inventory/mixup-hints/{id}/dismiss", id)), status().isOk());
        assertThat(dismissed.get("status").asString()).isEqualTo("DISMISSED");
        assertThat(dismissed.get("decidedBy").asString()).isEqualTo(USER.toString());
        assertThat(dismissed.get("decidedAt").asString()).isNotBlank();
        JsonNode again = hints();
        assertThat(again).hasSize(1);
        assertThat(again.get(0).get("status").asString()).isEqualTo("DISMISSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mixup_hints WHERE stocktake_id = ?::uuid", Integer.class,
                stocktakeId)).isEqualTo(1);
        mvc.perform(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", id))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIXUP_HINT_CLOSED"));
    }

    @Test
    void acceptedPairPostsCompensatedLines() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        JsonNode accepted = call(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", id)), status().isOk());
        assertThat(accepted.get("status").asString()).isEqualTo("ACCEPTED");
        assertThat(accepted.get("decidedBy").asString()).isEqualTo(USER.toString());
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());

        UUID doc = jdbc.queryForObject("SELECT document_id FROM stocktakes WHERE id = ?::uuid", UUID.class, stocktakeId);
        JsonNode lines = call(owner(get("/api/v1/inventory/documents/{id}", doc)), status().isOk()).get("lines");
        assertThat(lines).hasSize(3);
        JsonNode shortage = line(lines, x, -4);
        JsonNode mixSurplus = line(lines, y, 4);
        JsonNode plain = line(lines, y, 1);
        assertThat(shortage.get("reason").asString()).isEqualTo("STOCKTAKE_MIXUP");
        assertThat(mixSurplus.get("reason").asString()).isEqualTo("STOCKTAKE_MIXUP");
        assertThat(plain.has("reason")).isFalse();
        assertThat(shortage.get("linkedLineId").asString()).isEqualTo(mixSurplus.get("id").asString());
        assertThat(mixSurplus.get("linkedLineId").asString()).isEqualTo(shortage.get("id").asString());
        assertThat(plain.has("linkedLineId")).isFalse();
        assertThat(onHand(x)).isEqualTo(6);
        assertThat(onHand(y)).isEqualTo(8);
    }

    static JsonNode line(JsonNode lines, UUID product, int qty) {
        return StreamSupport.stream(lines.spliterator(), false)
                .filter(l -> l.get("productId").asString().equals(product.toString()) && l.get("quantity").asInt() == qty)
                .findFirst().orElseThrow(() -> new AssertionError("no line " + product + " " + qty + " in " + lines));
    }

    @Test
    void notAcceptedPairPostsOrdinaryLines() throws Exception {
        count(6, 8);
        hints();
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        UUID doc = jdbc.queryForObject("SELECT document_id FROM stocktakes WHERE id = ?::uuid", UUID.class, stocktakeId);
        JsonNode lines = call(owner(get("/api/v1/inventory/documents/{id}", doc)), status().isOk()).get("lines");
        assertThat(lines).hasSize(2);
        assertThat(line(lines, x, -4).has("reason")).isFalse();
        assertThat(line(lines, y, 5).has("reason")).isFalse();
    }

    @Test
    void hintsNeverPostAnything() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        call(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", id)), status().isOk());
        assertThat(onHand(x)).isEqualTo(10);
        assertThat(onHand(y)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE stocktake_id = ?::uuid", Integer.class,
                stocktakeId)).isZero();
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        assertThat(onHand(x)).isEqualTo(6);
        assertThat(onHand(y)).isEqualTo(8);
    }

    @Test
    void listFiltersByStatusAndWarehouse() throws Exception {
        count(6, 8);
        hints();
        JsonNode all = call(owner(get("/api/v1/inventory/mixup-hints").param("status", "NEW").param("warehouseId",
                whId.toString())), status().isOk());
        assertThat(all).hasSize(1);
        assertThat(call(owner(get("/api/v1/inventory/mixup-hints").param("status", "ACCEPTED")), status().isOk())).isEmpty();
        mvc.perform(owner(get("/api/v1/inventory/mixup-hints").param("status", "BOGUS"))).andExpect(status().isBadRequest());
        assertThat(call(of(UUID.randomUUID(), get("/api/v1/inventory/mixup-hints")), status().isOk())).isEmpty();
    }

    @Test
    void foreignHintIs404() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        mvc.perform(of(UUID.randomUUID(), post("/api/v1/inventory/mixup-hints/{id}/accept", id)))
                .andExpect(status().isNotFound());
        mvc.perform(of(UUID.randomUUID(), post("/api/v1/inventory/mixup-hints/{id}/dismiss", id)))
                .andExpect(status().isNotFound());
        mvc.perform(of(UUID.randomUUID(), get("/api/v1/inventory/stocktakes/{id}/mixup-hints", stocktakeId)))
                .andExpect(status().isNotFound());
        mvc.perform(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", UUID.randomUUID())))
                .andExpect(status().isNotFound());
    }

    @Test
    void operatorCannotDecide() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        mvc.perform(as(post("/api/v1/inventory/mixup-hints/{id}/accept", id), company, "WAREHOUSE_OPERATOR", ""))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/v1/inventory/mixup-hints/{id}/dismiss", id), company, "WAREHOUSE_OPERATOR", ""))
                .andExpect(status().isForbidden());
        // an operator reads them
        mvc.perform(as(get("/api/v1/inventory/mixup-hints"), company, "WAREHOUSE_OPERATOR", "")).andExpect(status().isOk());
        // a company admin decides
        mvc.perform(as(post("/api/v1/inventory/mixup-hints/{id}/dismiss", id), company, "COMPANY_ADMIN", ""))
                .andExpect(status().isOk());
    }

    @Test
    void extraLineSurplusPairsWithShortage() throws Exception {
        UUID z = product("MX-3");
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm biała', group_name = 'Taśmy', unit_cost = 4.00 WHERE id = ?", z);
        UUID place = jdbc.queryForObject(
                "SELECT id FROM warehouse_locations WHERE warehouse_id = ? AND code = 'A-02'", UUID.class, whId);
        call(owner(post("/api/v1/inventory/stocktakes/{id}/lines", stocktakeId))
                .content("{\"productId\":\"%s\",\"locationId\":\"%s\",\"counted\":4}".formatted(z, place)), status().isOk());
        count(6, 3); // X -4; Y even; Z +4 as an extra line
        JsonNode list = hints();
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("surplusProductId").asString()).isEqualTo(z.toString());
        assertThat(list.get(0).get("valueDiff").asString()).isEqualTo("8.00"); // 4 x (4.00 - 2.00)
    }
}
