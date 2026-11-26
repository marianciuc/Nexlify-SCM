package com.marianciuc.nexifly.inventory.stock;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;

/** 💰 fields are cut for roles without cost access (note 03 §5.1, T-WMS-08 / T-SEC-07). */
class CostVisibilityIT extends IntegrationTestBase {

    @Test
    void warehouseOperatorSeesQuantitiesButNoCosts() throws Exception {
        mvc.perform(as(get("/api/v1/inventory/stock-levels"), AGRO, "WAREHOUSE_OPERATOR", "SELL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].onHand").isNumber())
                .andExpect(jsonPath("$[0].value").doesNotExist());
        mvc.perform(as(get("/api/v1/inventory/batches"), AGRO, "WAREHOUSE_OPERATOR", "SELL"))
                .andExpect(jsonPath("$[0].batchNo").isString())
                .andExpect(jsonPath("$[0].unitCost").doesNotExist())
                .andExpect(jsonPath("$[0].movements[0].unitCost").doesNotExist());
        mvc.perform(as(get("/api/v1/warehouses"), AGRO, "WAREHOUSE_OPERATOR", "SELL"))
                .andExpect(jsonPath("$[0].code").isString())
                .andExpect(jsonPath("$[0].stockValue").doesNotExist());
        mvc.perform(as(get("/api/v1/inventory/documents"), AGRO, "WAREHOUSE_OPERATOR", "SELL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].type").isString())
                .andExpect(jsonPath("$[*].costs").isEmpty())
                .andExpect(jsonPath("$[*].value").isEmpty());
    }

    @Test
    void supervisorAndSalesManagerSeeCosts() throws Exception {
        mvc.perform(as(get("/api/v1/inventory/stock-levels"), AGRO, "WAREHOUSE_SUPERVISOR", "SELL"))
                .andExpect(jsonPath("$[0].value").isString());
        mvc.perform(as(get("/api/v1/seller/offers"), AGRO, "SALES_MANAGER", "SELL"))
                .andExpect(jsonPath("$.content[0].unitCost").isString())
                .andExpect(jsonPath("$.content[0].marginPct").isNumber());
    }

    @Test
    void platformAdminAndBuyerGetNoCostFields() throws Exception {
        mvc.perform(as(get("/api/v1/catalog/products").param("scope", "admin"), PLATFORM, "PLATFORM_ADMIN", "PLATFORM"))
                .andExpect(status().isOk());
        mvc.perform(buyer(get("/api/v1/catalog/master-products/20000000-0000-0000-0000-000000000001")))
                .andExpect(jsonPath("$.params[0].value").isString())   // non-money "value" outside /inventory stays
                .andExpect(jsonPath("$.offers[0].tiers[0].unitPrice").isString());
        mvc.perform(as(get("/api/v1/seller/offers"), AGRO, "WAREHOUSE_OPERATOR", "SELL"))
                .andExpect(jsonPath("$.content[0].netPrice").isString())
                .andExpect(jsonPath("$.content[0].unitCost").doesNotExist())
                .andExpect(jsonPath("$.content[0].marginPct").doesNotExist());
    }
}
