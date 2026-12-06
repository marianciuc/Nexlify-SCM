package com.marianciuc.nexifly.inventory.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;

/** A product without an offer, even with stock, shows up on no buyer path. */
class PrivateProductInvisibleIT extends IntegrationTestBase {

    /** Seeded ACTIVE master "Folia stretch" and its GTIN: the private product carries the same GTIN. */
    static final String FOLIA_MASTER = "20000000-0000-0000-0000-000000000001";
    static final String FOLIA_GTIN = "5901234123457";

    @Autowired
    JdbcTemplate jdbc;

    UUID company;
    UUID product;
    String name;

    @BeforeEach
    void privateProductWithStock() throws Exception {
        company = UUID.randomUUID();
        name = "Prywatny sznurek " + UUID.randomUUID().toString().substring(0, 8);
        MvcResult r = mvc.perform(as(post("/api/v1/inventory/products"), company, "COMPANY_ADMIN", "SELL")
                .content("{\"sku\":\"PRIV-1\",\"name\":\"" + name + "\",\"gtin\":\"" + FOLIA_GTIN
                        + "\",\"categoryId\":\"chemicals-cleaning\"}")).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        product = UUID.fromString(JsonText.mapper().readTree(r.getResponse().getContentAsString()).get("id")
                .asString());
        UUID warehouse = jdbc.queryForObject("SELECT id FROM warehouses LIMIT 1", UUID.class);
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received,
                                     on_hand, unit_cost)
                VALUES (?, ?, ?, ?, 'B-PRIV', now(), 500, 500, 2.00)""", UUID.randomUUID(), company, product,
                warehouse);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM offers WHERE id = ?", Long.class, product)).isZero();
    }

    private String body(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b)
            throws Exception {
        MvcResult r = mvc.perform(b).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isLessThan(500);
        return r.getResponse().getContentAsString();
    }

    @Test
    void notInBuyerCatalog() throws Exception {
        String all = body(buyer(get("/api/v1/catalog/master-products").param("q", name)));
        assertThat(all).doesNotContain(name).doesNotContain(product.toString()).doesNotContain(company.toString());
        String folia = body(buyer(get("/api/v1/catalog/master-products/{id}", FOLIA_MASTER)));
        assertThat(folia).doesNotContain(company.toString());
    }

    @Test
    void notInOffersByIds() throws Exception {
        mvc.perform(buyer(get("/api/v1/catalog/offers").param("ids", product.toString())))
                .andExpect(status().isOk()).andExpect(r -> assertThat(r.getResponse().getContentAsString())
                        .isEqualTo("[]"));
    }

    @Test
    void notInSourcing() throws Exception {
        String quote = body(buyer(post("/api/v1/catalog/pricing/quote")).content(
                "{\"lines\":[{\"offerId\":\"" + product + "\",\"qty\":10}],\"dropOff\":{\"lat\":52.7,\"lon\":15.2}}"));
        assertThat(quote).doesNotContain(company.toString());
    }

    @Test
    void notInBestOffers() throws Exception {
        String best = body(buyer(get("/api/v1/catalog/master-products/{id}/best-offers", FOLIA_MASTER)
                .param("qty", "10")));
        assertThat(best).doesNotContain(company.toString()).doesNotContain(product.toString());
    }

    @Test
    void notInMatchingCandidates() throws Exception {
        String found = body(seller(get("/api/v1/catalog/master/search").param("gtin", FOLIA_GTIN).param("q", name)));
        // the response echoes the query; the private product must not appear as a candidate
        assertThat(found).doesNotContain(product.toString()).doesNotContain(company.toString());
    }

    @Test
    void noOfferUpsertedInOutbox() {
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'OfferUpserted'",
                Long.class, product)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'ProductUpserted'",
                Long.class, product)).isEqualTo(1);
    }
}
