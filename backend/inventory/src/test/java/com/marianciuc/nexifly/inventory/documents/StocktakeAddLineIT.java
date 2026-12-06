package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import com.marianciuc.nexifly.inventory.common.JsonText;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Extra stocktake lines: a product found in a place where the sheet has no line for it. */
class StocktakeAddLineIT extends StocktakeItBase {

    UUID onSheet;
    UUID extra;
    UUID loc;

    @BeforeEach
    void stock() throws Exception {
        newCompany(false);
        onSheet = product("AL-1");
        extra = product("AL-2");
        jdbc.update("UPDATE products SET unit_cost = 7.50 WHERE id = ?", extra);
        receive(onSheet, "B1", 5, null);
        loc = defaultLocation();
    }

    @Test
    void addsLineForProductNotOnSheetAndPostingCreatesBatch() throws Exception {
        JsonNode sheet = start();
        String id = sheet.get("id").asString();
        JsonNode withExtra = addLine(id, extra, loc, 3, status().isOk());
        JsonNode added = StreamSupport.stream(withExtra.get("lines").spliterator(), false)
                .filter(l -> l.path("added").asBoolean(false)).findFirst().orElseThrow();
        assertThat(added.get("productId").asString()).isEqualTo(extra.toString());
        assertThat(added.get("expected").asInt()).isZero();
        assertThat(added.get("counted").asInt()).isEqualTo(3);
        assertThat(added.get("addedBy").asString()).isEqualTo(USER.toString());
        assertThat(added.get("addedAt").asString()).isNotBlank();
        assertThat(withExtra.get("positions").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM batches WHERE offer_id = ?", Integer.class, extra)).isZero();

        counts(id, Map.of(lineId(sheet, "B1"), 5));
        JsonNode posted = postStocktake(id);
        assertThat(posted.get("posted").get("differences").asInt()).isEqualTo(1);

        Map<String, Object> batch = jdbc.queryForMap(
                "SELECT on_hand, location_id, unit_cost, warehouse_id FROM batches WHERE offer_id = ?", extra);
        assertThat(((Number) batch.get("on_hand")).intValue()).isEqualTo(3);
        assertThat(batch.get("location_id")).isEqualTo(loc);
        assertThat(((java.math.BigDecimal) batch.get("unit_cost")).doubleValue()).isEqualTo(7.5);
        JsonNode line = inwOf(id).get("lines").get(0);
        assertThat(line.get("productId").asString()).isEqualTo(extra.toString());
        assertThat(line.get("quantity").asInt()).isEqualTo(3);
        assertThat(line.get("unitCost").asString()).isEqualTo("7.50");
        // the stocktake sheet's added line now points at the batch it created
        UUID createdBatch = jdbc.queryForObject("SELECT id FROM batches WHERE offer_id = ?", UUID.class, extra);
        assertThat(jdbc.queryForObject("SELECT batch_id FROM stocktake_lines WHERE stocktake_id = ?::uuid AND added",
                UUID.class, id)).isEqualTo(createdBatch);
    }

    @Test
    void duplicateOfExistingSheetLineIsRejected() throws Exception {
        String id = start().get("id").asString();
        addLine(id, onSheet, loc, 2, status().isUnprocessableContent());
        addLine(id, extra, loc, 2, status().isOk());
        mvc.perform(owner(post("/api/v1/inventory/stocktakes/{id}/lines", id))
                        .content(JsonText.write(addBody(extra, loc, 1))))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("STOCKTAKE_INVALID"));
        mvc.perform(owner(post("/api/v1/inventory/stocktakes/{id}/lines", id))
                        .content(JsonText.write(addBody(onSheet, loc, 1))))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("STOCKTAKE_INVALID"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stocktake_lines WHERE stocktake_id = ?::uuid", Integer.class,
                id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM batches WHERE offer_id = ?", Integer.class, onSheet))
                .isEqualTo(1);
    }

    @Test
    void addAfterCountingClosedIsRejected() throws Exception {
        JsonNode sheet = start();
        String id = sheet.get("id").asString();
        counts(id, Map.of(lineId(sheet, "B1"), 5)); // every line counted: COUNTED
        mvc.perform(owner(post("/api/v1/inventory/stocktakes/{id}/lines", id))
                        .content(JsonText.write(addBody(extra, loc, 3))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STOCKTAKE_INVALID_TRANSITION"));
    }

    @Test
    void countedMustBePositive() throws Exception {
        String id = start().get("id").asString();
        addLine(id, extra, loc, 0, status().isUnprocessableContent());
    }

    @Test
    void foreignOrArchivedProductIs404() throws Exception {
        String id = start().get("id").asString();
        UUID foreign = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, company_id, sku, name, created_at, updated_at) VALUES (?, ?, 'F-1', 'Obcy', now(), now())",
                foreign, UUID.randomUUID());
        mvc.perform(owner(post("/api/v1/inventory/stocktakes/{id}/lines", id))
                        .content(JsonText.write(addBody(foreign, loc, 3))))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        jdbc.update("UPDATE products SET status = 'ARCHIVED' WHERE id = ?", extra);
        addLine(id, extra, loc, 3, status().isNotFound());
        addLine(id, UUID.randomUUID(), loc, 3, status().isNotFound());
    }

    @Test
    void locationOfAnotherWarehouseIs404() throws Exception {
        String id = start().get("id").asString();
        plan(company, true); // more than one warehouse
        UUID other = warehouse(company, "M" + company.toString().substring(0, 6).toUpperCase());
        UUID foreignLoc = jdbc.queryForObject(
                "SELECT id FROM warehouse_locations WHERE warehouse_id = ? AND is_default", UUID.class, other);
        mvc.perform(owner(post("/api/v1/inventory/stocktakes/{id}/lines", id))
                        .content(JsonText.write(addBody(extra, foreignLoc, 3))))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("LOCATION_NOT_FOUND"));
        addLine(id, extra, UUID.randomUUID(), 3, status().isNotFound());
    }

    @Test
    void foreignStocktakeIs404AndOperatorMayAdd() throws Exception {
        String id = start().get("id").asString();
        mvc.perform(of(UUID.randomUUID(), post("/api/v1/inventory/stocktakes/{id}/lines", id))
                .content(JsonText.write(addBody(extra, loc, 3)))).andExpect(status().isNotFound());
        mvc.perform(as(post("/api/v1/inventory/stocktakes/{id}/lines", id), company, "WAREHOUSE_OPERATOR", "")
                .content(JsonText.write(addBody(extra, loc, 3)))).andExpect(status().isOk());
        mvc.perform(as(post("/api/v1/inventory/stocktakes/{id}/lines", id), company, "COMPANY_FINANCE", "")
                .content(JsonText.write(addBody(onSheet, loc, 3)))).andExpect(status().isForbidden());
    }

    @Test
    void renamedLocationStillReceivesTheBatchAtPosting() throws Exception {
        JsonNode sheet = start();
        String id = sheet.get("id").asString();
        addLine(id, extra, loc, 3, status().isOk());
        jdbc.update("UPDATE warehouse_locations SET code = 'RENAMED-1' WHERE id = ?", loc);
        counts(id, Map.of(lineId(sheet, "B1"), 5));
        int before = jdbc.queryForObject("SELECT count(*) FROM warehouse_locations WHERE warehouse_id = ?", Integer.class, whId);
        postStocktake(id);
        assertThat(jdbc.queryForObject("SELECT location_id FROM batches WHERE offer_id = ?", UUID.class, extra))
                .isEqualTo(loc);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM warehouse_locations WHERE warehouse_id = ?", Integer.class,
                whId)).isEqualTo(before);
    }

    @Test
    void deactivatedLocationAtPostingIsStocktakeInvalidNamingTheLine() throws Exception {
        JsonNode sheet = start();
        String id = sheet.get("id").asString();
        addLine(id, extra, loc, 3, status().isOk());
        counts(id, Map.of(lineId(sheet, "B1"), 5));
        jdbc.update("UPDATE warehouse_locations SET active = false WHERE id = ?", loc);
        mvc.perform(owner(post("/api/v1/inventory/stocktakes/{id}/post", id))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("STOCKTAKE_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("lineId"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM batches WHERE offer_id = ?", Integer.class, extra)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM stocktakes WHERE id = ?::uuid", String.class, id))
                .isEqualTo("COUNTED");
    }

    @Test
    void productArchivedBeforePostingIsStocktakeInvalidNamingTheLine() throws Exception {
        JsonNode sheet = start();
        String id = sheet.get("id").asString();
        addLine(id, extra, loc, 3, status().isOk());
        counts(id, Map.of(lineId(sheet, "B1"), 5));
        jdbc.update("UPDATE products SET status = 'ARCHIVED' WHERE id = ?", extra);
        mvc.perform(owner(post("/api/v1/inventory/stocktakes/{id}/post", id))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("STOCKTAKE_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("lineId"));
        // recounted to nothing, the sheet posts
        String added = jdbc.queryForObject("SELECT id::text FROM stocktake_lines WHERE stocktake_id = ?::uuid AND added",
                String.class, id);
        call(owner(post("/api/v1/inventory/stocktakes/{id}/recount", id)).content("{\"lineId\":\"" + added + "\"}"),
                status().isOk());
        counts(id, Map.of(added, 0));
        postStocktake(id);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM batches WHERE offer_id = ?", Integer.class, extra)).isZero();
    }

    @Test
    void addedLineCrossingTheReorderPointEmitsOneLowStockEvent() throws Exception {
        plan(company, true);
        UUID q = product("AL-3");
        receive(q, "Q1", 20, "A-01");
        call(owner(put("/api/v1/inventory/warehouses/{wh}/stock-levels/{p}", whId, q)).content("{\"min\":10}"),
                status().isOk());
        assertThat(lowEvents(q)).isZero();
        receive(extra, "E1", 1, "A-02");
        JsonNode sheet = start();
        String id = sheet.get("id").asString();
        // the extra line of q lies in another location than its batch
        UUID other = jdbc.queryForObject("SELECT id FROM warehouse_locations WHERE warehouse_id = ? AND code = 'A-02'",
                UUID.class, whId);
        addLine(id, q, other, 2, status().isOk());
        counts(id, Map.of(lineId(sheet, "Q1"), 5, lineId(sheet, "E1"), 1, lineId(sheet, "B1"), 5));
        postStocktake(id);
        assertThat(jdbc.queryForObject("SELECT sum(on_hand) FROM batches WHERE offer_id = ?", Integer.class, q))
                .isEqualTo(7);
        assertThat(lowEvents(q)).isEqualTo(1);
    }

    int lowEvents(UUID product) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = 'StockLevelLow' AND aggregate_id = ?",
                Integer.class, product);
    }
}
