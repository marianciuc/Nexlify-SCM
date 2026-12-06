package com.marianciuc.nexifly.inventory.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** Every path that creates an offer creates (or adopts) the company product with the same id, explicitly. */
class OfferCreatesProductIT extends IntegrationTestBase {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void submitProposalCreatesProductWithSameId() throws Exception {
        String gtin = gtin();
        String sku = sku();
        JsonNode r = submit(seller(post("/api/v1/catalog/proposals")), draft("Klej Omikron " + gtin, gtin, sku));
        UUID offerId = UUID.fromString(r.get("offerId").asString());

        Map<String, Object> product = jdbc.queryForMap("SELECT * FROM products WHERE id = ?", offerId);
        assertThat(product.get("company_id")).isEqualTo(AGRO);
        assertThat(product.get("sku")).isEqualTo(sku);
        assertThat(product.get("name")).isEqualTo("Klej Omikron " + gtin);
        assertThat(product.get("gtin")).isEqualTo(gtin);
        assertThat(product.get("category_id")).isEqualTo("chemicals-cleaning");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM products WHERE company_id = ? AND sku = ?", Long.class,
                AGRO, sku)).isEqualTo(1);
        // the mirrored columns of the offer come from the product
        Map<String, Object> offer = jdbc.queryForMap("SELECT * FROM offers WHERE id = ?", offerId);
        assertThat(offer.get("sku")).isEqualTo(sku);
        assertThat(offer.get("gross_weight_kg")).isEqualTo(product.get("gross_weight_kg"));
        assertThat(offer.get("dimensions_mm")).isEqualTo(product.get("dimensions_mm"));
        // ProductUpserted: once when the product is inserted, last one tells that it is published now
        assertThat(upserts(offerId)).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT payload->'payload'->>'published' FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'ProductUpserted' ORDER BY seq DESC LIMIT 1""",
                String.class, offerId)).isEqualTo("true");
        assertThat(jdbc.queryForObject("""
                SELECT payload->'payload'->>'published' FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'ProductUpserted' ORDER BY seq ASC LIMIT 1""",
                String.class, offerId)).isEqualTo("false");
    }

    @Test
    void submitOfferOnExistingMasterCreatesProduct() throws Exception {
        String masterId = newMaster();
        String sku = sku();
        JsonNode r = submit(seller(post("/api/v1/seller/offers")), offerDraft(masterId, sku));
        assertThat(r.get("outcome").asString()).isEqualTo("AUTO_LINKED");
        UUID offerId = UUID.fromString(r.get("offerId").asString());
        Map<String, Object> product = jdbc.queryForMap("SELECT * FROM products WHERE id = ?", offerId);
        assertThat(product.get("company_id")).isEqualTo(AGRO);
        assertThat(product.get("sku")).isEqualTo(sku);
        assertThat(product.get("name")).isEqualTo(
                jdbc.queryForObject("SELECT name FROM master_products WHERE id = ?::uuid", String.class, masterId));
    }

    @Test
    void legacyPathAdoptsUnpublishedProductWithSameSku() throws Exception {
        String sku = "FOL-" + UUID.randomUUID().toString().substring(0, 8);
        MvcResult created = mvc.perform(as(post("/api/v1/inventory/products"), AGRO, "COMPANY_ADMIN", "SELL")
                .content("{\"sku\":\"" + sku + "\",\"name\":\"Folia własna\"}")).andReturn();
        assertThat(created.getResponse().getStatus()).as(created.getResponse().getContentAsString()).isEqualTo(201);
        UUID productId = UUID.fromString(JsonText.mapper().readTree(created.getResponse().getContentAsString())
                .get("id").asString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM offers WHERE id = ?", Long.class, productId)).isZero();

        JsonNode r = submit(seller(post("/api/v1/seller/offers")), offerDraft(newMaster(), sku));
        assertThat(r.get("offerId").asString()).isEqualTo(productId.toString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM products WHERE company_id = ? AND sku = ?", Long.class,
                AGRO, sku)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT name FROM products WHERE id = ?", String.class, productId))
                .isEqualTo("Folia własna");
    }

    @Test
    void legacyPathKeepsOfferSkuExists() throws Exception {
        String sku = sku();
        submit(seller(post("/api/v1/seller/offers")), offerDraft(newMaster(), sku));
        mvc.perform(seller(post("/api/v1/seller/offers")).content(write(offerDraft(newMaster(), sku))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("OFFER_SKU_EXISTS"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM products WHERE company_id = ? AND sku = ?", Long.class,
                AGRO, sku)).isEqualTo(1);
    }

    @Test
    void erpImportUpsertCreatesProduct() throws Exception {
        String sku = "ERP-" + UUID.randomUUID().toString().substring(0, 8);
        MvcResult r = mvc.perform(put("/api/v1/catalog/offers/by-external/{id}", sku)
                        .header("Authorization", TestJwts.system())
                        .header("X-Acting-Company-Id", AGRO.toString())
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                        .content("{\"externalSku\":\"" + sku + "\",\"name\":\"Taśma ERP " + sku
                                + "\",\"netPrice\":\"22.40\",\"category\":\"chemicals-cleaning\",\"gtin\":\"" + gtin() + "\"}"))
                .andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        UUID offerId = UUID.fromString(JsonText.mapper().readTree(r.getResponse().getContentAsString())
                .get("offerId").asString());
        assertThat(jdbc.queryForObject("SELECT sku FROM products WHERE id = ? AND company_id = ?", String.class,
                offerId, AGRO)).isEqualTo(sku);
    }

    // ------------------------------------------------------------------ helpers

    private long upserts(UUID id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = 'ProductUpserted'", Long.class, id);
    }

    /** A fresh PROVISIONAL master product made by another seller, so Agro has no offer on it. */
    private String newMaster() throws Exception {
        String gtin = gtin();
        JsonNode r = submit(as(post("/api/v1/catalog/proposals"), MEGA, "SALES_MANAGER", "BUY,SELL"),
                draft("Ręcznik Omikron " + gtin, gtin, sku()));
        return jdbc.queryForObject("SELECT master_product_id::text FROM product_proposals WHERE id = ?::uuid",
                String.class, r.get("proposalId").asString());
    }

    private JsonNode submit(MockHttpServletRequestBuilder request, Map<String, Object> body) throws Exception {
        MvcResult r = mvc.perform(request.content(write(body))).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return JsonText.mapper().readTree(r.getResponse().getContentAsString());
    }

    static Map<String, Object> offerDraft(String masterId, String sku) {
        Map<String, Object> d = draft("ignored", "", sku);
        d.put("mode", "offer");
        d.put("masterProduct", Map.of("id", masterId));
        return d;
    }

    static Map<String, Object> draft(String name, String gtin, String sku) {
        Map<String, Object> product = new LinkedHashMap<>();
        product.put("name", name);
        product.put("brand", "Testowa");
        product.put("gtin", gtin);
        product.put("category", "chemicals-cleaning");
        product.put("unit", "szt.");
        product.put("attributes", Map.of("capacity", "", "ph", "", "adrClass", "none", "sds", "attached"));
        product.put("grossWeightKg", "1,2");
        product.put("dimensionsMm", "100 × 100 × 200");
        product.put("perPallet", 120);
        product.put("photos", List.of());
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("mode", "proposal");
        d.put("masterProduct", null);
        d.put("product", product);
        d.put("offer", Map.of("sku", sku, "batchPolicy", "FEFO", "moq", 1, "multiple", 1, "warehouseId", ""));
        d.put("price", Map.of("mode", "manual", "netPrice", "12.90", "unitCost", "8.00", "markupPct", "",
                "tiers", List.of(Map.of("minQty", 1, "unitPrice", "12.90"))));
        d.put("stock", Map.of("later", true, "warehouseId", "", "quantity", 0, "batch", "", "expiry", "",
                "location", ""));
        d.put("bestSimilarity", 0.4);
        return d;
    }

    /** Random valid GTIN-13 (prefix 29, in-store range). */
    static String gtin() {
        StringBuilder body = new StringBuilder("29");
        for (int i = 0; i < 10; i++) {
            body.append(ThreadLocalRandom.current().nextInt(10));
        }
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (body.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return body + String.valueOf((10 - sum % 10) % 10);
    }

    static String sku() {
        return "T-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    static String write(Object value) {
        return JsonText.mapper().writeValueAsString(value);
    }
}
