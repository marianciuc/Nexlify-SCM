package com.marianciuc.nexifly.inventory.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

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
    // positive control: the same kind of product, published by another company
    UUID sibling;
    UUID siblingCompany;
    String siblingName;
    String siblingGtin;
    String token;

    @BeforeEach
    void privateProductAndPublishedSibling() throws Exception {
        token = UUID.randomUUID().toString().substring(0, 8);
        UUID warehouse = jdbc.queryForObject("SELECT id FROM warehouses LIMIT 1", UUID.class);

        company = UUID.randomUUID();
        name = "Sznurek " + token + " prywatny";
        product = create(company, "PRIV-1", name, FOLIA_GTIN);
        stock(company, product, warehouse);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM offers WHERE id = ?", Long.class, product)).isZero();

        siblingCompany = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                                  max_documents_per_month, version, updated_at)
                VALUES (?, 'MAGAZYN', 'MARKET', '', 3, 3, NULL, 1, now())""", siblingCompany);
        siblingName = "Sznurek " + token + " opublikowany";
        siblingGtin = gtin();
        sibling = create(siblingCompany, "PUB-1", siblingName, siblingGtin);
        stock(siblingCompany, sibling, warehouse);
        MvcResult r = mvc.perform(as(post("/api/v1/inventory/products/{id}/publish", sibling), siblingCompany,
                "COMPANY_ADMIN", "SELL").content("{\"netPrice\":\"12.90\",\"moq\":1,\"multiple\":1}")).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT status FROM offers WHERE id = ?", String.class, sibling))
                .isEqualTo("ACTIVE");
    }

    private UUID create(UUID owner, String sku, String productName, String gtin) throws Exception {
        MvcResult r = mvc.perform(as(post("/api/v1/inventory/products"), owner, "COMPANY_ADMIN", "SELL")
                .content("{\"sku\":\"" + sku + "\",\"name\":\"" + productName + "\",\"gtin\":\"" + gtin
                        + "\",\"categoryId\":\"chemicals-cleaning\"}")).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return UUID.fromString(JsonText.mapper().readTree(r.getResponse().getContentAsString()).get("id")
                .asString());
    }

    private void stock(UUID owner, UUID id, UUID warehouse) {
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received,
                                     on_hand, unit_cost)
                VALUES (?, ?, ?, ?, 'B-PRIV', now(), 500, 500, 2.00)""", UUID.randomUUID(), owner, id, warehouse);
    }

    private String ok(MockHttpServletRequestBuilder b) throws Exception {
        MvcResult r = mvc.perform(b).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        return r.getResponse().getContentAsString();
    }

    @Test
    void notInBuyerCatalog() throws Exception {
        String found = ok(buyer(get("/api/v1/catalog/master-products").param("q", token)));
        assertThat(found).contains(siblingName).doesNotContain(name).doesNotContain(product.toString())
                .doesNotContain(company.toString());
    }

    @Test
    void notInOffersByIds() throws Exception {
        assertThat(ok(buyer(get("/api/v1/catalog/offers").param("ids", sibling.toString())))).contains(
                sibling.toString());
        assertThat(ok(buyer(get("/api/v1/catalog/offers").param("ids", product + "," + sibling))))
                .contains(sibling.toString()).doesNotContain(product.toString());
        assertThat(ok(buyer(get("/api/v1/catalog/offers").param("ids", product.toString())))).isEqualTo("[]");
    }

    @Test
    void notInSourcing() throws Exception {
        String quoted = ok(buyer(post("/api/v1/catalog/pricing/quote")).content(
                "{\"lines\":[{\"offerId\":\"" + sibling + "\",\"qty\":10}],\"dropOff\":{\"lat\":52.7,\"lon\":15.2}}"));
        assertThat(quoted).contains(siblingCompany.toString());
        MvcResult r = mvc.perform(buyer(post("/api/v1/catalog/pricing/quote")).content(
                "{\"lines\":[{\"offerId\":\"" + product + "\",\"qty\":10}],\"dropOff\":{\"lat\":52.7,\"lon\":15.2}}"))
                .andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isBetween(200, 499);
        assertThat(r.getResponse().getContentAsString()).doesNotContain(company.toString());
        assertThat(r.getResponse().getStatus() == 200 ? r.getResponse().getContentAsString() : "")
                .doesNotContain("\"sellerCompanyId\"");
    }

    @Test
    void notInBestOffers() throws Exception {
        // the private product carries the GTIN of this seeded master: it is not ranked next to the seeded sellers
        String best = ok(buyer(get("/api/v1/catalog/master-products/{id}/best-offers", FOLIA_MASTER)
                .param("qty", "10")));
        assertThat(best).contains(AGRO.toString()).doesNotContain(company.toString())
                .doesNotContain(product.toString());
        String siblingMaster = jdbc.queryForObject("SELECT master_product_id::text FROM offers WHERE id = ?",
                String.class, sibling);
        String own = ok(buyer(get("/api/v1/catalog/master-products/{id}/best-offers", siblingMaster)
                .param("qty", "1")));
        assertThat(own).doesNotContain(company.toString());
    }

    @Test
    void notInMatchingCandidates() throws Exception {
        String foliaSearch = ok(seller(get("/api/v1/catalog/master/search").param("gtin", FOLIA_GTIN)
                .param("q", "Sznurek " + token)));
        assertThat(foliaSearch).contains(FOLIA_MASTER).contains(siblingName)
                .doesNotContain(product.toString()).doesNotContain(company.toString());
        String published = ok(seller(get("/api/v1/catalog/master/search").param("gtin", siblingGtin)));
        assertThat(published).contains(siblingName);
    }

    @Test
    void noOfferUpsertedInOutbox() {
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'OfferUpserted'",
                Long.class, product)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'ProductUpserted'",
                Long.class, product)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'OfferUpserted'",
                Long.class, sibling)).isGreaterThanOrEqualTo(1);
    }

    private static String gtin() {
        StringBuilder body = new StringBuilder("29");
        for (int i = 0; i < 10; i++) {
            body.append(java.util.concurrent.ThreadLocalRandom.current().nextInt(10));
        }
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (body.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return body + String.valueOf((10 - sum % 10) % 10);
    }
}
