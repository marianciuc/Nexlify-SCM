package com.marianciuc.nexifly.inventory.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.location.LocationItBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Reorder-point history (V30): every write path of stock levels records old and new values, source and run. */
class StockLevelHistoryIT extends LocationItBase {

    UUID product;
    UUID level;

    @BeforeEach
    void stock() throws Exception {
        newCompany(false);
        product = product("SLH-1");
        receive(product, "B1", 12, null);
        level = jdbc.queryForObject("SELECT id FROM stock_levels WHERE offer_id = ? AND warehouse_id = ?", UUID.class,
                product, whId);
    }

    JsonNode history(UUID p, String query) throws Exception {
        return call(owner(get("/api/v1/inventory/products/{p}/stock-level-changes" + query, p)), status().isOk());
    }

    void putBounds(String body, org.springframework.test.web.servlet.ResultMatcher expected) throws Exception {
        mvc.perform(owner(put("/api/v1/inventory/stock-levels/{id}", level)).content(body)).andExpect(expected);
    }

    @Test
    void everyWritePathRecordsOldAndNew() throws Exception {
        mvc.perform(owner(put("/api/v1/inventory/stock-levels/{id}/reorder-point", level))
                .content("{\"reorderPoint\":5,\"notify\":[\"WSV\"]}")).andExpect(status().isNoContent());
        putBounds("{\"min\":10,\"max\":40,\"reorderQty\":25}", status().isNoContent());
        UUID created = product("SLH-NEW");
        call(owner(put("/api/v1/inventory/warehouses/{wh}/stock-levels/{p}", whId, created))
                .content("{\"min\":7,\"max\":30}"), status().isOk());

        JsonNode mine = history(product, "");
        assertThat(mine).hasSize(2);
        JsonNode newest = mine.get(0);
        assertThat(newest.get("oldReorderPoint").asInt()).isEqualTo(5);
        assertThat(newest.get("newReorderPoint").asInt()).isEqualTo(10);
        assertThat(newest.get("oldMaxLevel").isNull()).isTrue();
        assertThat(newest.get("newMaxLevel").asInt()).isEqualTo(40);
        assertThat(newest.get("newReorderQty").asInt()).isEqualTo(25);
        assertThat(newest.get("source").asString()).isEqualTo("MANUAL");
        assertThat(newest.get("warehouseCode").asString()).isEqualTo(whCode);
        assertThat(newest.get("actorEmail").asString()).isEqualTo("test@nexlify.test");
        JsonNode first = mine.get(1);
        assertThat(first.get("oldReorderPoint").asInt()).isZero();
        assertThat(first.get("newReorderPoint").asInt()).isEqualTo(5);

        JsonNode fresh = history(created, "");
        assertThat(fresh).hasSize(1);
        assertThat(fresh.get(0).get("oldReorderPoint").isNull()).isTrue();
        assertThat(fresh.get(0).get("oldMaxLevel").isNull()).isTrue();
        assertThat(fresh.get(0).get("newReorderPoint").asInt()).isEqualTo(7);
        assertThat(fresh.get(0).get("newMaxLevel").asInt()).isEqualTo(30);
    }

    @Test
    void unchangedValuesWriteNoRow() throws Exception {
        putBounds("{\"min\":10,\"max\":40,\"reorderQty\":25}", status().isNoContent());
        putBounds("{\"min\":10,\"max\":40,\"reorderQty\":25}", status().isNoContent());
        mvc.perform(owner(put("/api/v1/inventory/stock-levels/{id}/reorder-point", level))
                .content("{\"reorderPoint\":10,\"notify\":[\"WSV\"]}")).andExpect(status().isNoContent());
        assertThat(history(product, "")).hasSize(1);
    }

    @Test
    void forecastSourceAndRunIdStored() throws Exception {
        UUID run = UUID.randomUUID();
        putBounds("{\"min\":10,\"source\":\"FORECAST\",\"forecastRunId\":\"%s\"}".formatted(run), status().isNoContent());
        JsonNode row = history(product, "").get(0);
        assertThat(row.get("source").asString()).isEqualTo("FORECAST");
        assertThat(row.get("forecastRunId").asString()).isEqualTo(run.toString());
        putBounds("{\"min\":11}", status().isNoContent());
        JsonNode manual = history(product, "").get(0);
        assertThat(manual.get("source").asString()).isEqualTo("MANUAL");
        assertThat(manual.get("forecastRunId").isNull()).isTrue();
    }

    @Test
    void unknownSourceIs422() throws Exception {
        for (String body : new String[] {"{\"min\":10,\"source\":\"IMPORT\"}", "{\"min\":10,\"source\":\"robot\"}"}) {
            JsonNode err = call(owner(put("/api/v1/inventory/stock-levels/{id}", level)).content(body),
                    status().isUnprocessableEntity());
            assertThat(err.get("code").asString()).isEqualTo("REORDER_POINT_INVALID");
            assertThat(err.toString()).contains("source");
        }
        call(owner(put("/api/v1/inventory/stock-levels/{id}", level))
                .content("{\"min\":10,\"source\":\"MANUAL\",\"forecastRunId\":\"%s\"}".formatted(UUID.randomUUID())),
                status().isUnprocessableEntity());
        assertThat(history(product, "")).isEmpty();
    }

    @Test
    void listNewestFirstClampedAndIsolated() throws Exception {
        for (int i = 1; i <= 3; i++) {
            putBounds("{\"min\":%d}".formatted(i), status().isNoContent());
        }
        JsonNode all = history(product, "?limit=1000");
        assertThat(all.size()).isLessThanOrEqualTo(100).isEqualTo(3);
        assertThat(all.get(0).get("newReorderPoint").asInt()).isEqualTo(3);
        assertThat(all.get(2).get("newReorderPoint").asInt()).isEqualTo(1);
        assertThat(history(product, "?limit=1")).hasSize(1);
        assertThat(history(product, "?limit=0")).hasSize(1);
        mvc.perform(of(UUID.randomUUID(), get("/api/v1/inventory/products/{p}/stock-level-changes", product)))
                .andExpect(status().isNotFound());
    }

    @Test
    void updatedAtAndByAreSet() throws Exception {
        assertThat(jdbc.queryForObject("SELECT updated_at FROM stock_levels WHERE id = ?", Object.class, level)).isNull();
        putBounds("{\"min\":10}", status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT updated_at FROM stock_levels WHERE id = ?", Object.class, level))
                .isNotNull();
        assertThat(jdbc.queryForObject("SELECT updated_by FROM stock_levels WHERE id = ?", String.class, level))
                .isEqualTo("test@nexlify.test");
    }

    @Test
    void operatorReadsHistory() throws Exception {
        putBounds("{\"min\":10}", status().isNoContent());
        JsonNode rows = call(as(get("/api/v1/inventory/products/{p}/stock-level-changes", product), company,
                "WAREHOUSE_OPERATOR", ""), status().isOk());
        assertThat(rows).hasSize(1);
    }

    @Test
    void v917SupplierPresent() {
        var row = jdbc.queryForMap("SELECT name, is_supplier, company_id FROM counterparties WHERE id = ?",
                UUID.fromString("91700000-0000-0000-0000-000000000001"));
        assertThat(row.get("name")).isEqualTo("Pak-Serwis sp. z o.o.");
        assertThat(row.get("is_supplier")).isEqualTo(true);
        assertThat(row.get("company_id")).isEqualTo(UUID.fromString("00000000-0000-0000-0000-000000000020"));
    }
}
