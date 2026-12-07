package com.marianciuc.nexifly.inventory.trade.price;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.ObjectMapper;

/** Trade price lists over HTTP on the real schema; every test works in its own company. */
class TradePriceListApiIT extends IntegrationTestBase {

    static final String URL = "/api/v1/inventory/trade-price-lists";
    static final String PRODUCTS = "/api/v1/inventory/products";

    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    UUID company;

    @BeforeEach
    void freshCompany() {
        company = UUID.randomUUID();
    }

    MockHttpServletRequestBuilder sales(MockHttpServletRequestBuilder b) {
        return as(b, company, "SALES_MANAGER", "");
    }

    MockHttpServletRequestBuilder operator(MockHttpServletRequestBuilder b) {
        return as(b, company, "WAREHOUSE_OPERATOR", "");
    }

    String product(UUID owner, String sku) throws Exception {
        String res = mvc.perform(as(post(PRODUCTS), owner, "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR", "")
                        .content("{\"sku\":\"" + sku + "\",\"name\":\"Produkt " + sku + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    String create(String name, String items) throws Exception {
        String res = mvc.perform(sales(post(URL)).content("{\"name\":\"" + name + "\",\"items\":" + items + "}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    static String item(String product, Object minQty, String price) {
        return "{\"productId\":\"%s\",\"minQty\":%s,\"netPrice\":%s}".formatted(product, minQty, price);
    }

    ResultActions call(MockHttpServletRequestBuilder b) throws Exception {
        return mvc.perform(b);
    }

    @Test
    void createWithTiersAndReadBack() throws Exception {
        String a = product(company, "A-1");
        String b = product(company, "B-1");
        String items = "[" + item(a, 10, "8.5") + "," + item(a, 1, "10.12345") + "," + item(b, "null", "3") + "]";
        String id = create("Hurt", items);
        call(sales(get(URL + "/" + id))).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Hurt"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].sku").value("A-1"))
                .andExpect(jsonPath("$.items[0].name").value("Produkt A-1"))
                .andExpect(jsonPath("$.items[0].minQty").value(1))
                .andExpect(jsonPath("$.items[0].netPrice").value(10.1235))
                .andExpect(jsonPath("$.items[1].minQty").value(10))
                .andExpect(jsonPath("$.items[2].sku").value("B-1"))
                .andExpect(jsonPath("$.items[2].minQty").value(1));
        // PUT replaces the tiers and may rename, set a period and archive through the flag
        call(sales(put(URL + "/" + id)).content("{\"name\":\"Hurt 2\",\"validFrom\":\"2026-01-01\","
                + "\"validTo\":\"2026-12-31\",\"items\":[" + item(b, 5, "2") + "]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Hurt 2"))
                .andExpect(jsonPath("$.validFrom").value("2026-01-01"))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].minQty").value(5));
        call(sales(get(URL + "?status=ALL&q=hurt"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].itemCount").value(1));
        call(sales(get(URL + "?status=BAD"))).andExpect(status().isBadRequest());
    }

    @Test
    void duplicateMinQtyForOneProductIs422() throws Exception {
        String a = product(company, "A-1");
        call(sales(post(URL)).content("{\"name\":\"Dup\",\"items\":[" + item(a, 5, "1") + "," + item(a, 5, "2") + "]}"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        call(sales(post(URL)).content("{\"name\":\"Neg\",\"items\":[" + item(a, 5, "-1") + "]}"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        call(sales(post(URL)).content("{\"name\":\"NegQty\",\"items\":[" + item(a, -1, "1") + "]}"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        call(sales(post(URL)).content("{\"name\":\"Big\",\"items\":[" + item(a, 1, "1e12") + "]}"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        call(sales(post(URL)).content("{\"name\":\"NoPrice\",\"items\":[{\"productId\":\"" + a + "\"}]}"))
                .andExpect(status().isBadRequest());
        call(sales(post(URL)).content("{\"name\":\"NoProduct\",\"items\":[{\"netPrice\":1}]}"))
                .andExpect(status().isBadRequest());
        call(sales(post(URL)).content("{\"name\":\"Null\",\"items\":[null]}")).andExpect(status().isBadRequest());
        // the same quantity for two different products is fine
        String b = product(company, "B-1");
        call(sales(post(URL)).content("{\"name\":\"Ok\",\"items\":[" + item(a, 5, "1") + "," + item(b, 5, "2") + "]}"))
                .andExpect(status().isCreated());
    }

    @Test
    void periodAndNameAreValidated() throws Exception {
        call(sales(post(URL)).content("{\"name\":\"P\",\"validFrom\":\"2026-02-01\",\"validTo\":\"2026-01-01\"}"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_PERIOD_INVALID"));
        call(sales(post(URL)).content("{\"name\":\" \"}")).andExpect(status().isBadRequest());
        call(sales(post(URL)).content("{\"name\":\"" + "x".repeat(129) + "\"}")).andExpect(status().isBadRequest());
        // an empty list is fine; a second list of the same name is a conflict, in another company it is not
        call(sales(post(URL)).content("{\"name\":\"Jedyny\"}")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.items.length()").value(0));
        call(sales(post(URL)).content("{\"name\":\" Jedyny \"}")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRICE_LIST_NAME_EXISTS"));
        call(as(post(URL), UUID.randomUUID(), "SALES_MANAGER", "").content("{\"name\":\"Jedyny\"}"))
                .andExpect(status().isCreated());
        String other = create("Inny", "[]");
        call(sales(put(URL + "/" + other)).content("{\"name\":\"Jedyny\"}")).andExpect(status().isConflict());
        call(sales(put(URL + "/" + other)).content("{\"name\":\"Inny\",\"validFrom\":\"2026-01-01\"}"))
                .andExpect(status().isOk());
        call(sales(post(URL)).content("{\"name\":\"Too many\",\"items\":" + "[{\"productId\":null}".repeat(1)
                + ",{}".repeat(2000) + "]}")).andExpect(status().isBadRequest());
    }

    @Test
    void foreignProductInItemIs404() throws Exception {
        String foreign = product(UUID.randomUUID(), "F-1");
        call(sales(post(URL)).content("{\"name\":\"Obcy\",\"items\":[" + item(foreign, 1, "1") + "]}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        call(sales(post(URL)).content("{\"name\":\"Brak\",\"items\":[" + item(UUID.randomUUID().toString(), 1, "1")
                + "]}")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        String own = product(company, "A-1");
        String id = create("Moja", "[" + item(own, 1, "1") + "]");
        call(sales(put(URL + "/" + id)).content("{\"name\":\"Moja\",\"items\":[" + item(foreign, 1, "1") + "]}"))
                .andExpect(status().isNotFound());
        // the failed save changed nothing
        call(sales(get(URL + "/" + id))).andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void foreignPriceListIs404() throws Exception {
        String id = create("Moja", "[]");
        UUID stranger = UUID.randomUUID();
        call(as(get(URL + "/" + id), stranger, "SALES_MANAGER", "")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRICE_LIST_NOT_FOUND"));
        call(as(put(URL + "/" + id), stranger, "SALES_MANAGER", "").content("{\"name\":\"X\"}"))
                .andExpect(status().isNotFound());
        call(as(post(URL + "/" + id + "/archive"), stranger, "SALES_MANAGER", "")).andExpect(status().isNotFound());
        call(sales(get(URL + "/not-a-uuid"))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRICE_LIST_NOT_FOUND"));
        call(as(get(URL + "?status=ALL"), stranger, "SALES_MANAGER", "")).andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void archivedListStaysReadable() throws Exception {
        String a = product(company, "A-1");
        String id = create("Stara", "[" + item(a, 1, "4") + "]");
        call(sales(post(URL + "/" + id + "/archive"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
        call(sales(post(URL + "/" + id + "/archive"))).andExpect(status().isOk());
        call(sales(get(URL + "/" + id))).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.items.length()").value(1));
        call(sales(get(URL))).andExpect(jsonPath("$.content.length()").value(0));
        call(sales(get(URL + "?status=ARCHIVED"))).andExpect(jsonPath("$.content.length()").value(1));
        // the flag brings it back
        call(sales(put(URL + "/" + id)).content("{\"name\":\"Stara\",\"active\":true}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));
    }

    @Test
    void operatorGetsNoNetPriceKeys() throws Exception {
        String a = product(company, "A-1");
        String id = create("Cennik", "[" + item(a, 1, "4") + "]");
        String body = call(operator(get(URL + "/" + id))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].sku").value("A-1"))
                .andExpect(jsonPath("$.items[0].minQty").value(1))
                .andExpect(jsonPath("$.items[0].netPrice").doesNotExist()).andReturn().getResponse()
                .getContentAsString();
        assertThat(body).doesNotContain("netPrice");
        call(operator(get(URL))).andExpect(status().isOk());
        call(sales(get(URL + "/" + id))).andExpect(jsonPath("$.items[0].netPrice").value(4.0));
    }

    @Test
    void writesNeedASalesRole() throws Exception {
        for (String role : new String[]{"WAREHOUSE_OPERATOR", "PURCHASER", "COMPANY_FINANCE"}) {
            call(as(post(URL), company, role, "").content("{\"name\":\"X\"}")).andExpect(status().isForbidden());
        }
        String id = create("Moja", "[]");
        call(as(post(URL + "/" + id + "/archive"), company, "PURCHASER", "")).andExpect(status().isForbidden());
        call(as(get(URL + "/" + id), company, "PURCHASER", "")).andExpect(status().isOk());
        call(as(post(URL), company, "COMPANY_ADMIN", "").content("{\"name\":\"Admin\"}")).andExpect(status().isCreated());
        call(as(post(URL), company, "WAREHOUSE_SUPERVISOR", "").content("{\"name\":\"Sup\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void counterpartyPriceListMustBeOwn() throws Exception {
        String list = create("Hurt", "[]");
        String cp = mvc.perform(as(post("/api/v1/inventory/counterparties"), company, "COMPANY_ADMIN", "")
                        .content("{\"name\":\"Klient\",\"isCustomer\":true,\"priceListId\":\"" + list + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.priceListId").value(list)).andReturn()
                .getResponse().getContentAsString();
        String cpId = json.readTree(cp).get("id").asString();
        String foreign = json.readTree(mvc.perform(as(post(URL), UUID.randomUUID(), "SALES_MANAGER", "")
                .content("{\"name\":\"Obca\"}")).andReturn().getResponse().getContentAsString()).get("id").asString();
        for (String bad : new String[]{foreign, UUID.randomUUID().toString()}) {
            call(as(put("/api/v1/inventory/counterparties/" + cpId), company, "COMPANY_ADMIN", "")
                    .content("{\"name\":\"Klient\",\"isCustomer\":true,\"priceListId\":\"" + bad + "\"}"))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRICE_LIST_NOT_FOUND"));
        }
        Integer assigned = jdbc.queryForObject("SELECT count(*) FROM counterparties WHERE id = ?::uuid AND price_list_id = ?::uuid",
                Integer.class, cpId, list);
        assertThat(assigned).isEqualTo(1);
    }

    @Test
    void hugeExponentPriceIs422Fast() throws Exception {
        String a = product(company, "A-1");
        long t0 = System.nanoTime();
        call(sales(post(URL)).content("{\"name\":\"Huge\",\"items\":[" + item(a, 1, "1e999999999") + "]}"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(5_000);
    }

    @Test
    void concurrentPutsOfOneListAllSucceed() throws Exception {
        String a = product(company, "A-1");
        String id = create("Wyścig", "[" + item(a, 1, "1") + "]");
        int n = 6;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(n);
        java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(n);
        try {
            java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                results.add(pool.submit(() -> {
                    barrier.await();
                    return mvc.perform(sales(put(URL + "/" + id)).content("{\"name\":\"Wyścig\",\"items\":["
                            + item(a, 1, "2") + "," + item(a, 5, "1") + "]}")).andReturn().getResponse().getStatus();
                }));
            }
            for (var f : results) {
                assertThat(f.get(60, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        call(sales(get(URL + "/" + id))).andExpect(jsonPath("$.items.length()").value(2));
    }

    @Test
    void nameDuplicateIsRecognisedByConstraintOrSqlState() {
        var cause = new java.sql.SQLException("dup", "23505");
        assertThat(TradePriceListService.isNameDuplicate(new RuntimeException(cause))).isTrue();
        assertThat(TradePriceListService.isNameDuplicate(new RuntimeException(new java.sql.SQLException("x", "23503"))))
                .isFalse();
        assertThat(TradePriceListService.isNameDuplicate(new RuntimeException("boom"))).isFalse();
    }
}
