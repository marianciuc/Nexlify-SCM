package com.marianciuc.nexifly.inventory.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.ObjectMapper;

/** The base sale price of a product: 4 decimals, hidden from and ignored for a warehouse operator. */
class ProductSalePriceIT extends IntegrationTestBase {

    static final String URL = "/api/v1/inventory/products";

    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    UUID company;

    @BeforeEach
    void freshCompany() {
        company = UUID.randomUUID();
    }

    MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder b) {
        return as(b, company, "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR", "");
    }

    MockHttpServletRequestBuilder operator(MockHttpServletRequestBuilder b) {
        return as(b, company, "WAREHOUSE_OPERATOR", "");
    }

    String body(String sku, String price) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"N " + sku + "\"" + (price == null ? "" : ",\"salePriceNet\":" + price)
                + "}";
    }

    String id(String response) throws Exception {
        return json.readTree(response).get("id").asString();
    }

    BigDecimal stored(String id) {
        return jdbc.queryForObject("SELECT sale_price_net FROM products WHERE id = ?::uuid", BigDecimal.class, id);
    }

    @Test
    void salePriceRoundTripsWithFourDecimals() throws Exception {
        String res = mvc.perform(admin(post(URL)).content(body("S-1", "12.34567"))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.salePriceNet").value(12.3457)).andReturn().getResponse().getContentAsString();
        String id = id(res);
        assertThat(stored(id)).isEqualByComparingTo("12.3457");
        mvc.perform(admin(get(URL + "/" + id))).andExpect(jsonPath("$.salePriceNet").value(12.3457));
        mvc.perform(admin(get(URL + "?q=S-1"))).andExpect(jsonPath("$.content[0].salePriceNet").value(12.3457));
        mvc.perform(admin(put(URL + "/" + id)).content(body("S-1", "0"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.salePriceNet").value(0.0));
        assertThat(stored(id)).isEqualByComparingTo("0");
        mvc.perform(admin(post(URL)).content(body("S-2", null))).andExpect(status().isCreated());
    }

    @Test
    void operatorProductViewHasNoSalePriceNet() throws Exception {
        String id = id(mvc.perform(admin(post(URL)).content(body("S-1", "5"))).andReturn().getResponse()
                .getContentAsString());
        String one = mvc.perform(operator(get(URL + "/" + id))).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(one).doesNotContain("salePriceNet");
        String page = mvc.perform(operator(get(URL))).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(page).doesNotContain("salePriceNet");
        // an operator's input is ignored: on create nothing is stored, on update the stored price stays
        String created = mvc.perform(operator(post(URL)).content(body("S-2", "99"))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertThat(created).doesNotContain("salePriceNet");
        assertThat(stored(id(created))).isNull();
        mvc.perform(admin(put(URL + "/" + id)).content(body("S-1", "5")));
        mvc.perform(operator(put(URL + "/" + id)).content(body("S-1", "99")));
        assertThat(stored(id)).isEqualByComparingTo("5");
    }

    @Test
    void putWithoutPriceKeepsIt() throws Exception {
        String id = id(mvc.perform(admin(post(URL)).content(body("S-1", "7.5"))).andReturn().getResponse()
                .getContentAsString());
        mvc.perform(admin(put(URL + "/" + id)).content(body("S-1", null))).andExpect(status().isOk())
                .andExpect(jsonPath("$.salePriceNet").value(7.5));
        mvc.perform(admin(put(URL + "/" + id)).content(body("S-1", "null"))).andExpect(status().isOk());
        assertThat(stored(id)).isEqualByComparingTo("7.5");
    }

    @Test
    void clearFlagClearsIt() throws Exception {
        String id = id(mvc.perform(admin(post(URL)).content(body("S-1", "7.5"))).andReturn().getResponse()
                .getContentAsString());
        mvc.perform(admin(put(URL + "/" + id)).content(
                "{\"sku\":\"S-1\",\"name\":\"N\",\"clearSalePrice\":false}")).andExpect(status().isOk());
        assertThat(stored(id)).isEqualByComparingTo("7.5");
        mvc.perform(admin(put(URL + "/" + id)).content(
                "{\"sku\":\"S-1\",\"name\":\"N\",\"clearSalePrice\":true}")).andExpect(status().isOk());
        assertThat(stored(id)).isNull();
    }

    @Test
    void operatorClearFlagIsIgnored() throws Exception {
        String res = mvc.perform(operator(post(URL)).content(
                "{\"sku\":\"S-9\",\"name\":\"N\",\"clearSalePrice\":true,\"salePriceNet\":5}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(stored(id(res))).isNull();
    }

    @Test
    void priceTogetherWithClearFlagIs422() throws Exception {
        mvc.perform(admin(post(URL)).content(
                "{\"sku\":\"S-1\",\"name\":\"N\",\"clearSalePrice\":true,\"salePriceNet\":5}"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        Integer n = jdbc.queryForObject("SELECT count(*) FROM products WHERE company_id = ?", Integer.class, company);
        assertThat(n).isZero();
    }

    @Test
    void negativeIs422() throws Exception {
        mvc.perform(admin(post(URL)).content(body("S-1", "-0.0001"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        mvc.perform(admin(post(URL)).content(body("S-1", "1e12"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        long t0 = System.nanoTime();
        mvc.perform(admin(post(URL)).content(body("S-1", "1e999999999"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(5_000);
        Integer n = jdbc.queryForObject("SELECT count(*) FROM products WHERE company_id = ?", Integer.class, company);
        assertThat(n).isZero();
        String id = id(mvc.perform(admin(post(URL)).content(body("S-1", "3"))).andReturn().getResponse()
                .getContentAsString());
        mvc.perform(admin(put(URL + "/" + id)).content(body("S-1", "-1"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRICE_TIER_INVALID"));
        assertThat(stored(id)).isEqualByComparingTo("3");
    }
}
