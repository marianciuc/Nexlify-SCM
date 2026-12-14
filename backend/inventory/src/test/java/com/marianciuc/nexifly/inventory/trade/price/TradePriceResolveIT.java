package com.marianciuc.nexifly.inventory.trade.price;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.ObjectMapper;

/** Price resolution over HTTP on the real schema. */
@Tag("integration")
class TradePriceResolveIT extends IntegrationTestBase {

    static final String CP = "/api/v1/inventory/counterparties";
    static final String RESOLVE = "/api/v1/inventory/trade-prices/resolve";
    static final String ADMIN = "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR";

    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    UUID company;

    @BeforeEach
    void freshCompany() {
        company = UUID.randomUUID();
    }

    String created(String url, String body) throws Exception {
        String res = mvc.perform(as(post(url), company, ADMIN, "").content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    String product(String sku, String salePrice) throws Exception {
        return created("/api/v1/inventory/products", "{\"sku\":\"" + sku + "\",\"name\":\"P " + sku + "\""
                + (salePrice == null ? "" : ",\"salePriceNet\":" + salePrice) + "}");
    }

    String customer(String extra) throws Exception {
        return created(CP, "{\"name\":\"Klient\",\"isCustomer\":true" + extra + "}");
    }

    ResultActions resolve(UUID owner, String roles, String counterparty, String lines) throws Exception {
        return mvc.perform(as(post(RESOLVE), owner, roles, "").content("{\"counterpartyId\":\"" + counterparty
                + "\",\"date\":\"2026-06-15\",\"lines\":" + lines + "}"));
    }

    static String line(String product, String unit, int qty) {
        return "{\"productId\":\"%s\",\"unit\":%s,\"quantity\":%d}".formatted(product,
                unit == null ? "null" : "\"" + unit + "\"", qty);
    }

    @Test
    void cartonOf12PricesPerLineUnit() throws Exception {
        String p = product("C-1", "2.0");
        String cp = customer("");
        mvc.perform(as(put("/api/v1/inventory/products/" + p + "/units"), company, ADMIN, "")
                .content("[{\"unitCode\":\"karton\",\"factor\":12}]")).andExpect(status().isOk());
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, "karton", 2) + "," + line(p, null, 3) + "]")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].unitNetPrice").value(24.0))
                .andExpect(jsonPath("$[0].baseQuantity").value(24))
                .andExpect(jsonPath("$[0].quantity").value(2))
                .andExpect(jsonPath("$[0].priceSource").value("BASE"))
                .andExpect(jsonPath("$[0].vatRate").value("23"))
                .andExpect(jsonPath("$[1].unitNetPrice").value(2.0))
                .andExpect(jsonPath("$[1].baseQuantity").value(3));
    }

    @Test
    void foreignCounterpartyIs404() throws Exception {
        String p = product("F-1", "2.0");
        String cp = customer("");
        resolve(UUID.randomUUID(), "SALES_MANAGER", cp, "[" + line(p, null, 1) + "]")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("COUNTERPARTY_NOT_FOUND"));
        resolve(company, "SALES_MANAGER", UUID.randomUUID().toString(), "[" + line(p, null, 1) + "]")
                .andExpect(status().isNotFound());
        resolve(company, "SALES_MANAGER", cp, "[" + line(UUID.randomUUID().toString(), null, 1) + "]")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    void archivedPriceListOfCounterpartyIsIgnored() throws Exception {
        String p = product("L-1", "10.0");
        String list = created("/api/v1/inventory/trade-price-lists",
                "{\"name\":\"Hurt\",\"items\":[{\"productId\":\"" + p + "\",\"minQty\":1,\"netPrice\":5}]}");
        String cp = customer(",\"priceListId\":\"" + list + "\",\"discountPct\":10");
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, null, 1) + "]")
                .andExpect(jsonPath("$[0].priceSource").value("PRICE_LIST"))
                .andExpect(jsonPath("$[0].unitNetPrice").value(4.5))
                .andExpect(jsonPath("$[0].discountPct").value(10));
        mvc.perform(as(post("/api/v1/inventory/trade-price-lists/" + list + "/archive"), company, "SALES_MANAGER", ""))
                .andExpect(status().isOk());
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, null, 1) + "]")
                .andExpect(jsonPath("$[0].priceSource").value("BASE"))
                .andExpect(jsonPath("$[0].unitNetPrice").value(9.0));
    }

    @Test
    void individualPriceAndManualAndQuantityRules() throws Exception {
        String p = product("I-1", null);
        String cp = customer(",\"discountPct\":10");
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, null, 1) + "]")
                .andExpect(jsonPath("$[0].priceSource").value("MANUAL"))
                .andExpect(jsonPath("$[0].unitNetPrice").doesNotExist());
        mvc.perform(as(put(CP + "/" + cp + "/prices"), company, "SALES_MANAGER", "")
                .content("[{\"productId\":\"" + p + "\",\"minQty\":1,\"netPrice\":3}]")).andExpect(status().isOk());
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, null, 1) + "]")
                .andExpect(jsonPath("$[0].priceSource").value("INDIVIDUAL"))
                .andExpect(jsonPath("$[0].unitNetPrice").value(3.0))
                .andExpect(jsonPath("$[0].discountPct").value(0));
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, null, 0) + "]")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRICE_QUANTITY_INVALID"));
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, null, -5) + "]").andExpect(status().isUnprocessableContent());
    }

    @Test
    void belowCostFlagOnlyForCostRoles() throws Exception {
        String p = product("B-1", "2.0");
        String cp = customer("");
        jdbc.update("UPDATE products SET unit_cost = 3 WHERE id = ?::uuid", p);
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, null, 1) + "]")
                .andExpect(jsonPath("$[0].unitCost").value(3.0))
                .andExpect(jsonPath("$[0].belowCost").value(true));
        resolve(company, "PURCHASER", cp, "[" + line(p, null, 1) + "]")
                .andExpect(jsonPath("$[0].unitNetPrice").value(2.0))
                .andExpect(jsonPath("$[0].unitCost").doesNotExist())
                .andExpect(jsonPath("$[0].belowCost").doesNotExist());
        // a pure operator sees neither the prices nor the cost
        String body = resolve(company, "WAREHOUSE_OPERATOR", cp, "[" + line(p, null, 1) + "]")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("unitNetPrice", "discountPct", "priceSource", "unitCost", "belowCost");
    }

    @Test
    void emptyLinesAnswerAnEmptyListAfterTheCounterpartyCheck() throws Exception {
        String cp = customer("");
        resolve(company, "SALES_MANAGER", cp, "[]").andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        resolve(UUID.randomUUID(), "SALES_MANAGER", cp, "[]").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_NOT_FOUND"));
    }

    @Test
    void priceListOutsideItsOwnPeriodFallsBackToBase() throws Exception {
        String p = product("PER-1", "10.0");
        String list = created("/api/v1/inventory/trade-price-lists",
                "{\"name\":\"Stara\",\"validFrom\":\"2026-01-01\",\"validTo\":\"2026-03-31\",\"items\":[{\"productId\":\""
                        + p + "\",\"minQty\":1,\"netPrice\":5}]}");
        String cp = customer(",\"priceListId\":\"" + list + "\"");
        // the resolve date of these tests is 2026-06-15: after the list ended
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, null, 1) + "]")
                .andExpect(jsonPath("$[0].priceSource").value("BASE")).andExpect(jsonPath("$[0].unitNetPrice").value(10.0));
        mvc.perform(as(post(RESOLVE), company, "SALES_MANAGER", "").content("{\"counterpartyId\":\"" + cp
                + "\",\"date\":\"2026-02-01\",\"lines\":[" + line(p, null, 1) + "]}"))
                .andExpect(jsonPath("$[0].priceSource").value("PRICE_LIST")).andExpect(jsonPath("$[0].unitNetPrice").value(5.0));
    }

    @Test
    void costZeroMeansUnknownAndCartonCostIsMultipliedByFactor() throws Exception {
        String p = product("COST-1", "20.0");
        String cp = customer("");
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, null, 1) + "]")
                .andExpect(jsonPath("$[0].unitCost").doesNotExist()).andExpect(jsonPath("$[0].belowCost").doesNotExist());
        jdbc.update("UPDATE products SET unit_cost = 1.5 WHERE id = ?::uuid", p);
        mvc.perform(as(put("/api/v1/inventory/products/" + p + "/units"), company, ADMIN, "")
                .content("[{\"unitCode\":\"karton\",\"factor\":12}]")).andExpect(status().isOk());
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, "karton", 2) + "," + line(p, "karton", 5) + "]")
                .andExpect(jsonPath("$[0].unitCost").value(18.0)).andExpect(jsonPath("$[0].belowCost").value(false))
                .andExpect(jsonPath("$[1].unitCost").value(18.0)).andExpect(jsonPath("$[1].unitNetPrice").value(240.0));
        resolve(company, "SALES_MANAGER", cp, "[" + line(p, "karton", 200000000) + "]")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("UNIT_CONVERSION_INVALID"));
    }
}
