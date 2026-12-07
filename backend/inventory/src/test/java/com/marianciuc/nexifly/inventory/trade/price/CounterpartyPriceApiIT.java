package com.marianciuc.nexifly.inventory.trade.price;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.ObjectMapper;

/** Individual prices of a counterparty over HTTP. */
class CounterpartyPriceApiIT extends IntegrationTestBase {

    static final String CP = "/api/v1/inventory/counterparties";

    @Autowired
    ObjectMapper json;

    UUID company;
    String customer;
    String productA;
    String productB;

    @BeforeEach
    void setUp() throws Exception {
        company = UUID.randomUUID();
        customer = created(CP, "{\"name\":\"Klient\",\"isCustomer\":true}");
        productA = created("/api/v1/inventory/products", "{\"sku\":\"A-1\",\"name\":\"Aaa\"}");
        productB = created("/api/v1/inventory/products", "{\"sku\":\"B-1\",\"name\":\"Bbb\"}");
    }

    String created(String url, String body) throws Exception {
        String res = mvc.perform(as(post(url), company, "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR", "").content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    MockHttpServletRequestBuilder sales(MockHttpServletRequestBuilder b) {
        return as(b, company, "SALES_MANAGER", "");
    }

    ResultActions call(MockHttpServletRequestBuilder b) throws Exception {
        return mvc.perform(b);
    }

    static String price(String product, Object minQty, String price, String from, String to) {
        return "{\"productId\":\"%s\",\"minQty\":%s,\"netPrice\":%s,\"validFrom\":%s,\"validTo\":%s}".formatted(product,
                minQty, price, from == null ? "null" : "\"" + from + "\"", to == null ? "null" : "\"" + to + "\"");
    }

    @Test
    void putReplacesSet() throws Exception {
        String url = CP + "/" + customer + "/prices";
        call(sales(get(url))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        call(sales(put(url)).content("[" + price(productB, 1, "2.5", null, null) + ","
                + price(productA, 10, "1.1", "2026-01-01", "2026-06-30") + "," + price(productA, 1, "1.5", null, null)
                + "]")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].sku").value("A-1"))
                .andExpect(jsonPath("$[0].minQty").value(1))
                .andExpect(jsonPath("$[1].minQty").value(10))
                .andExpect(jsonPath("$[1].validFrom").value("2026-01-01"))
                .andExpect(jsonPath("$[2].sku").value("B-1")).andExpect(jsonPath("$[2].netPrice").value(2.5));
        call(sales(put(url)).content("[" + price(productB, "null", "9", null, null) + "]")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        call(sales(get(url))).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].sku").value("B-1"))
                .andExpect(jsonPath("$[0].netPrice").value(9.0)).andExpect(jsonPath("$[0].minQty").value(1))
                .andExpect(jsonPath("$[0].name").value("Bbb"));
        call(sales(put(url)).content("[]")).andExpect(status().isOk());
        call(sales(get(url))).andExpect(jsonPath("$.length()").value(0));
        call(sales(put(url)).content("null")).andExpect(status().isBadRequest());
    }

    @Test
    void periodInvalidIs422() throws Exception {
        String url = CP + "/" + customer + "/prices";
        call(sales(put(url)).content("[" + price(productA, 1, "1", "2026-03-01", "2026-02-01") + "]"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_PERIOD_INVALID"));
        call(sales(put(url)).content("[" + price(productA, 1, "1", "2026-03-01", "2026-03-01") + "]"))
                .andExpect(status().isOk());
        // an invalid save leaves the stored set alone
        call(sales(put(url)).content("[" + price(productA, 1, "1", "2026-03-01", "2026-02-01") + "]"))
                .andExpect(status().isUnprocessableContent());
        call(sales(get(url))).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void tiersAreValidated() throws Exception {
        String url = CP + "/" + customer + "/prices";
        call(sales(put(url)).content("[" + price(productA, 1, "-1", null, null) + "]"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        call(sales(put(url)).content("[" + price(productA, 1, "1", null, null) + "," + price(productA, 1, "2", null, null)
                + "]")).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        // the same quantity in two periods is allowed
        call(sales(put(url)).content("[" + price(productA, 1, "1", "2026-01-01", "2026-01-31") + ","
                + price(productA, 1, "2", "2026-02-01", null) + "]")).andExpect(status().isOk());
    }

    @Test
    void foreignProductIs404() throws Exception {
        UUID other = UUID.randomUUID();
        String res = mvc.perform(as(post("/api/v1/inventory/products"), other, "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR", "")
                .content("{\"sku\":\"F-1\",\"name\":\"Obcy\"}")).andReturn().getResponse().getContentAsString();
        String foreign = json.readTree(res).get("id").asString();
        call(sales(put(CP + "/" + customer + "/prices")).content("[" + price(foreign, 1, "1", null, null) + "]"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    void foreignCounterpartyIs404() throws Exception {
        UUID stranger = UUID.randomUUID();
        String url = CP + "/" + customer + "/prices";
        call(as(get(url), stranger, "SALES_MANAGER", "")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_NOT_FOUND"));
        call(as(put(url), stranger, "SALES_MANAGER", "").content("[]")).andExpect(status().isNotFound());
        call(sales(get(CP + "/" + UUID.randomUUID() + "/prices"))).andExpect(status().isNotFound());
        call(sales(get(CP + "/nope/prices"))).andExpect(status().isNotFound());
    }

    @Test
    void operatorReadsWithoutPricesAndCannotWrite() throws Exception {
        String url = CP + "/" + customer + "/prices";
        call(sales(put(url)).content("[" + price(productA, 1, "1", null, null) + "]")).andExpect(status().isOk());
        String body = call(as(get(url), company, "WAREHOUSE_OPERATOR", "")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].sku").value("A-1")).andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("netPrice");
        call(as(put(url), company, "WAREHOUSE_OPERATOR", "").content("[]")).andExpect(status().isForbidden());
        call(as(put(url), company, "PURCHASER", "").content("[]")).andExpect(status().isForbidden());
    }

    @Test
    void overlappingPeriodsWithSameMinQtyAreAllowed() throws Exception {
        String url = CP + "/" + customer + "/prices";
        call(sales(put(url)).content("[" + price(productA, 1, "1", "2026-01-01", "2026-06-30") + ","
                + price(productA, 1, "2", "2026-03-01", "2026-12-31") + "]")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        call(sales(get(url))).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void sameProductMinQtyAndValidFromTwiceIs422() throws Exception {
        String url = CP + "/" + customer + "/prices";
        call(sales(put(url)).content("[" + price(productA, 1, "1", "2026-01-01", null) + ","
                + price(productA, 1, "2", "2026-01-01", "2026-02-01") + "]"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
    }

    @Test
    void hugeExponentPriceIs422Fast() throws Exception {
        long t0 = System.nanoTime();
        call(sales(put(CP + "/" + customer + "/prices")).content("[" + price(productA, 1, "1e999999999", null, null)
                + "]")).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(5_000);
    }

    @Test
    void concurrentReplacesOfOneSetAllSucceed() throws Exception {
        String url = CP + "/" + customer + "/prices";
        int n = 6;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(n);
        java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(n);
        try {
            java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                results.add(pool.submit(() -> {
                    barrier.await();
                    return mvc.perform(sales(put(url)).content("[" + price(productA, 1, "1", null, null) + ","
                            + price(productA, 10, "0.9", null, null) + "]")).andReturn().getResponse().getStatus();
                }));
            }
            for (var f : results) {
                assertThat(f.get(60, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        call(sales(get(url))).andExpect(jsonPath("$.length()").value(2));
    }
}
