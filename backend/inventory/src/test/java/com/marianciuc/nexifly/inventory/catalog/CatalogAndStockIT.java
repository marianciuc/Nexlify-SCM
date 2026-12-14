package com.marianciuc.nexifly.inventory.catalog;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;

/** Shape checks against the TS types of the lead-owned endpoints (buyer catalog, seller offers, warehouses, stock). */
class CatalogAndStockIT extends IntegrationTestBase {

    @Test
    void catalogPageHasFacetsAndHidesMerged() throws Exception {
        mvc.perform(buyer(get("/api/v1/catalog/master-products")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").isString())
                .andExpect(jsonPath("$.items[0].categoryPath").isArray())
                .andExpect(jsonPath("$.items[*].status", everyItem(not("MERGED"))))
                .andExpect(jsonPath("$.totalProducts").isNumber())
                .andExpect(jsonPath("$.totalSellers").isNumber())
                .andExpect(jsonPath("$.categories[*].id", hasItem("packaging")))
                .andExpect(jsonPath("$.sellers[*].name", hasItem("Agro-Pol S.A.")));
        mvc.perform(buyer(get("/api/v1/catalog/master-products").param("q", "stretch").param("category", "packaging")
                        .param("availability", "now").param("sort", "priceAsc")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].offers[0].tiers[0].unitPrice").isString())
                .andExpect(jsonPath("$.items[0].offers[0].seller.score").isNumber());
    }

    @Test
    void masterProductDetailAndMergedRedirect() throws Exception {
        mvc.perform(buyer(get("/api/v1/catalog/master-products/20000000-0000-0000-0000-000000000001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gtin").value("5901234123457"))
                .andExpect(jsonPath("$.categoryId").value("packaging"))
                .andExpect(jsonPath("$.offers[0].priceSource").isString())
                .andExpect(jsonPath("$.offers[0].deliveryFrom").isString())
                .andExpect(jsonPath("$.offers[0].productName").doesNotExist())
                .andExpect(jsonPath("$.warehouses").isNumber());
        mvc.perform(buyer(get("/api/v1/catalog/master-products/20000000-0000-0000-0000-000000000008")))
                .andExpect(jsonPath("$.status").value("MERGED"))
                .andExpect(jsonPath("$.mergedIntoId").value("20000000-0000-0000-0000-000000000007"));
        mvc.perform(buyer(get("/api/v1/catalog/master-products/" + UUID.randomUUID())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CATALOG_PRODUCT_NOT_FOUND"));
    }

    @Test
    void offersByIdsCarryCheckoutExtras() throws Exception {
        mvc.perform(as(get("/api/v1/catalog/offers").param("ids",
                        "00000000-0000-0000-0001-000000000001,00000000-0000-0000-0001-000000000003"),
                        BALTYK, "SYSTEM_INTERNAL", "BUY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value("00000000-0000-0000-0001-000000000001"))
                .andExpect(jsonPath("$[0].productName").value("Nawóz NPK 15-15-15 25 kg"))
                .andExpect(jsonPath("$[0].vatRate").value(23))
                .andExpect(jsonPath("$[0].commissionRatePct").value(3))
                .andExpect(jsonPath("$[0].unitCostEstimate").value("62.00"))
                .andExpect(jsonPath("$[0].warehouseId").value("00000000-0000-0000-0002-000000000020"))
                .andExpect(jsonPath("$[0].categoryId").value("agro-fertilizers"));
        mvc.perform(buyer(get("/api/v1/catalog/offers").param("ids", "00000000-0000-0000-0001-000000000001")))
                .andExpect(jsonPath("$[0].unitCostEstimate").doesNotExist());
    }

    @Test
    void sellerOffersPageSummaryAndStatusFsm() throws Exception {
        mvc.perform(seller(get("/api/v1/seller/offers").param("page", "0").param("size", "20")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].netPrice").isString())
                .andExpect(jsonPath("$.content[0].marginPct").isNumber())
                .andExpect(jsonPath("$.content[0].reservations.orders").isNumber())
                .andExpect(jsonPath("$.content[0].warehouseIds").isArray())
                .andExpect(jsonPath("$.content[0].masterStatus").isString());
        mvc.perform(seller(get("/api/v1/seller/offers/summary")))
                .andExpect(jsonPath("$.activeTotal").isNumber())
                .andExpect(jsonPath("$.lowMargin").isNumber())
                .andExpect(jsonPath("$.outOfStock").isNumber());
        String offer = "30000000-0000-0000-0000-000000000012";
        mvc.perform(seller(post("/api/v1/seller/offers/{id}/pause", offer))).andExpect(jsonPath("$.status").value("PAUSED"));
        mvc.perform(seller(post("/api/v1/seller/offers/{id}/pause", offer))).andExpect(jsonPath("$.status").value("PAUSED"));
        mvc.perform(seller(post("/api/v1/seller/offers/{id}/resume", offer))).andExpect(jsonPath("$.status").value("ACTIVE"));
        // foreign offer (Mega-Trade) → 404
        mvc.perform(seller(post("/api/v1/seller/offers/{id}/pause", "30000000-0000-0000-0000-000000000003")))
                .andExpect(status().isNotFound());
        mvc.perform(buyer(get("/api/v1/seller/offers"))).andExpect(status().isForbidden());
    }

    @Test
    void warehousesCrudAndSlimList() throws Exception {
        mvc.perform(warehouse(get("/api/v1/warehouses")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].code", hasItem("SZC1")))
                .andExpect(jsonPath("$[0].stockValue").isString())
                .andExpect(jsonPath("$[0].fillPct").isNumber());
        String body = """
                {"code":"tst%d","name":"Magazyn testowy","address":"ul. Testowa 1, Szczecin","docks":2,
                 "hours":"pn–pt 08:00–16:00","zones":"Regały","pin":{"lat":53.4,"lng":14.5}}""".formatted(System.nanoTime() % 1000);
        mvc.perform(warehouse(post("/api/v1/warehouses")).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lat").value(53.4))
                .andExpect(jsonPath("$.stockValue").value("0.00"));
        mvc.perform(warehouse(post("/api/v1/warehouses")).content("{\"code\":\"SZC1\",\"name\":\"dup\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("WAREHOUSE_CODE_TAKEN"));
        mvc.perform(seller(get("/api/v1/seller/warehouses")))
                .andExpect(jsonPath("$[0].id").isString()).andExpect(jsonPath("$[0].code").isString());
    }

    @Test
    void stockLevelsReorderPointAndLowList() throws Exception {
        mvc.perform(warehouse(get("/api/v1/inventory/stock-levels")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].warehouseCode").isString())
                .andExpect(jsonPath("$[0].notify").isArray())
                .andExpect(jsonPath("$[0].value").isString())
                .andExpect(jsonPath("$[0].batches").isArray());
        mvc.perform(warehouse(put("/api/v1/inventory/stock-levels/{id}/reorder-point", "50000000-0000-0000-0000-000000000001"))
                        .content("{\"reorderPoint\":90,\"notify\":[\"WSV\",\"OWN\"]}"))
                .andExpect(status().isNoContent());
        mvc.perform(warehouse(put("/api/v1/inventory/stock-levels/{id}/reorder-point", "50000000-0000-0000-0000-000000000001"))
                        .content("{\"reorderPoint\":90,\"notify\":[\"BAD\"]}"))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(seller(get("/api/v1/inventory/stock/low")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].kind", notNullValue()))
                .andExpect(jsonPath("$[0].coverageDays").isNumber());
    }
}
