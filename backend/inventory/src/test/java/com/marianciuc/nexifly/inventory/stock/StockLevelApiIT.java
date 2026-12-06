package com.marianciuc.nexifly.inventory.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.stream.StreamSupport;

import com.marianciuc.nexifly.inventory.location.LocationItBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** {@code PUT /api/v1/inventory/stock-levels/{id}}: min / max / reorder quantity. */
class StockLevelApiIT extends LocationItBase {

    UUID level;

    @BeforeEach
    void stock() throws Exception {
        newCompany(false);
        UUID product = product("SL-1");
        receive(product, "B1", 12, null);
        level = jdbc.queryForObject("SELECT id FROM stock_levels WHERE offer_id = ? AND warehouse_id = ?", UUID.class,
                product, whId);
    }

    void put(String body, org.springframework.test.web.servlet.ResultMatcher expected) throws Exception {
        mvc.perform(owner(put("/api/v1/inventory/stock-levels/{id}", level)).content(body)).andExpect(expected);
    }

    @Test
    void boundsAreStoredAndListed() throws Exception {
        put("{\"min\":10,\"max\":40,\"reorderQty\":25}", status().isNoContent());
        JsonNode row = StreamSupport.stream(call(owner(get("/api/v1/inventory/stock-levels")), status().isOk())
                .spliterator(), false).filter(n -> n.get("id").asString().equals(level.toString())).findFirst()
                .orElseThrow();
        assertThat(row.get("reorderPoint").asInt()).isEqualTo(10);
        assertThat(row.get("max").asInt()).isEqualTo(40);
        assertThat(row.get("reorderQty").asInt()).isEqualTo(25);
    }

    // ------------------------------------------------------------ a product without a stock row

    int skus;

    UUID zeroStock() {
        return product("SL-ZERO-" + ++skus);
    }

    JsonNode putFor(UUID warehouse, UUID product, String body, org.springframework.test.web.servlet.ResultMatcher expected)
            throws Exception {
        return call(owner(put("/api/v1/inventory/warehouses/{wh}/stock-levels/{p}", warehouse, product)).content(body),
                expected);
    }

    @Test
    void boundsCanBeSavedForAProductWithoutAnyStockRow() throws Exception {
        UUID p = zeroStock();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_levels WHERE offer_id = ?", Integer.class, p)).isZero();
        JsonNode ref = putFor(whId, p, "{\"min\":10,\"max\":40,\"reorderQty\":25}", status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_levels WHERE offer_id = ? AND warehouse_id = ?",
                Integer.class, p, whId)).isEqualTo(1);
        JsonNode row = StreamSupport.stream(call(owner(get("/api/v1/inventory/stock-levels")), status().isOk())
                .spliterator(), false).filter(n -> n.get("id").asString().equals(ref.get("id").asString())).findFirst()
                .orElseThrow();
        assertThat(row.get("reorderPoint").asInt()).isEqualTo(10);
        assertThat(row.get("max").asInt()).isEqualTo(40);
        assertThat(row.get("reorderQty").asInt()).isEqualTo(25);
        assertThat(row.get("onHand").asInt()).isZero();
        // a second save updates the same row; the by-id endpoint reaches it too
        JsonNode again = putFor(whId, p, "{\"min\":12}", status().isOk());
        assertThat(again.get("id").asString()).isEqualTo(ref.get("id").asString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_levels WHERE offer_id = ?", Integer.class, p))
                .isEqualTo(1);
        put("{\"min\":13}", status().isNoContent());
    }

    @Test
    void boundsOfAProductInASecondWarehouseWork() throws Exception {
        plan(company, true); // more than one warehouse
        UUID second = warehouse(company, "N" + company.toString().substring(0, 6).toUpperCase());
        UUID p = zeroStock();
        putFor(second, p, "{\"min\":3}", status().isOk());
        assertThat(jdbc.queryForObject("SELECT reorder_point FROM stock_levels WHERE offer_id = ? AND warehouse_id = ?",
                Integer.class, p, second)).isEqualTo(3);
    }

    @Test
    void boundsForAnArchivedForeignOrUnknownProductOrWarehouseAre404() throws Exception {
        UUID archived = zeroStock();
        jdbc.update("UPDATE products SET status = 'ARCHIVED' WHERE id = ?", archived);
        putFor(whId, archived, "{\"min\":1}", status().isNotFound());
        UUID foreign = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, company_id, sku, name, created_at, updated_at) VALUES (?, ?, 'F-9', 'Obcy', now(), now())",
                foreign, UUID.randomUUID());
        mvc.perform(owner(put("/api/v1/inventory/warehouses/{wh}/stock-levels/{p}", whId, foreign)).content("{\"min\":1}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        mvc.perform(owner(put("/api/v1/inventory/warehouses/{wh}/stock-levels/{p}", UUID.randomUUID(), zeroStock()))
                .content("{\"min\":1}")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WAREHOUSE_NOT_FOUND"));
        mvc.perform(of(UUID.randomUUID(), put("/api/v1/inventory/warehouses/{wh}/stock-levels/{p}", whId, zeroStock()))
                .content("{\"min\":1}")).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_levels WHERE offer_id IN (?, ?)", Integer.class,
                archived, foreign)).isZero();
    }

    @Test
    void boundsForANewRowAreValidatedAndNeedProductWrite() throws Exception {
        UUID p = zeroStock();
        putFor(whId, p, "{\"min\":50,\"max\":40}", status().isUnprocessableContent());
        putFor(whId, p, "{\"max\":5}", status().isUnprocessableContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_levels WHERE offer_id = ?", Integer.class, p)).isZero();
        mvc.perform(as(put("/api/v1/inventory/warehouses/{wh}/stock-levels/{p}", whId, p), company, "WAREHOUSE_OPERATOR", "")
                .content("{\"min\":1}")).andExpect(status().isForbidden());
    }

    @Test
    void minAboveMaxIs422() throws Exception {
        put("{\"min\":50,\"max\":40}", status().isUnprocessableContent());
    }

    @Test
    void reorderQtyZeroIs422() throws Exception {
        put("{\"min\":5,\"reorderQty\":0}", status().isUnprocessableContent());
    }

    @Test
    void negativeValuesAre422() throws Exception {
        put("{\"min\":-1}", status().isUnprocessableContent());
        put("{\"min\":5,\"max\":-3}", status().isUnprocessableContent());
        put("{\"min\":5,\"reorderQty\":-2}", status().isUnprocessableContent());
        put("{\"max\":5}", status().isUnprocessableContent());
    }

    @Test
    void foreignLevelIs404() throws Exception {
        UUID other = UUID.randomUUID();
        mvc.perform(of(other, put("/api/v1/inventory/stock-levels/{id}", level)).content("{\"min\":1}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("STOCK_LEVEL_NOT_FOUND"));
    }

    @Test
    void operatorWithoutProductWriteIs403() throws Exception {
        mvc.perform(as(put("/api/v1/inventory/stock-levels/{id}", level), company, "WAREHOUSE_OPERATOR", "")
                .content("{\"min\":1}")).andExpect(status().isForbidden());
    }

    @Test
    void reorderPointEndpointStillWorksAndRefusesAboveMax() throws Exception {
        put("{\"min\":10,\"max\":40}", status().isNoContent());
        mvc.perform(owner(put("/api/v1/inventory/stock-levels/{id}/reorder-point", level))
                .content("{\"reorderPoint\":20,\"notify\":[\"WSV\"]}")).andExpect(status().isNoContent());
        mvc.perform(owner(put("/api/v1/inventory/stock-levels/{id}/reorder-point", level))
                .content("{\"reorderPoint\":50,\"notify\":[\"WSV\"]}")).andExpect(status().isUnprocessableContent());
    }
}
