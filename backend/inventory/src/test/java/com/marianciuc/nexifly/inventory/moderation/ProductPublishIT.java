package com.marianciuc.nexifly.inventory.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** {@code POST /api/v1/inventory/products/{id}/publish}: "Wystaw na rynku". */
class ProductPublishIT extends IntegrationTestBase {

    static final String ROLES = "COMPANY_ADMIN,SALES_MANAGER";
    static final String PUBLISH = "{\"netPrice\":\"12.90\",\"moq\":2,\"multiple\":2,\"leadTimeDays\":5}";

    @Autowired
    JdbcTemplate jdbc;

    UUID company;

    private UUID companyWithMarket(boolean market) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                                  max_documents_per_month, version, updated_at)
                VALUES (?, 'MAGAZYN', ?, '', 3, 3, NULL, 1, now())""", id, market ? "MARKET" : "");
        company = id;
        return id;
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b) {
        return as(b, company, ROLES, "SELL");
    }

    private UUID product(String gtin, String category) throws Exception {
        String json = "{\"sku\":\"" + OfferCreatesProductIT.sku() + "\",\"name\":\"Płyn publikacji "
                + UUID.randomUUID().toString().substring(0, 6) + "\""
                + (gtin == null ? "" : ",\"gtin\":\"" + gtin + "\"")
                + (category == null ? "" : ",\"categoryId\":\"" + category + "\"") + ",\"weightKg\":1.5}";
        MvcResult r = mvc.perform(as(post("/api/v1/inventory/products")).content(json)).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return UUID.fromString(JsonText.mapper().readTree(r.getResponse().getContentAsString()).get("id").asString());
    }

    private ResultActions publish(UUID product) throws Exception {
        return mvc.perform(as(post("/api/v1/inventory/products/{id}/publish", product)).content(PUBLISH));
    }

    private JsonNode publishOk(UUID product) throws Exception {
        MvcResult r = publish(product).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return JsonText.mapper().readTree(r.getResponse().getContentAsString());
    }

    @Test
    void publishRequiresGtinAndCategory() throws Exception {
        companyWithMarket(true);
        publish(product(null, "chemicals-cleaning")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("gtin")));
        publish(product(OfferCreatesProductIT.gtin(), null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("categoryId")));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM offers WHERE seller_company_id = ?", Long.class, company))
                .isZero();
    }

    @Test
    void publishRequiresMarket() throws Exception {
        companyWithMarket(false);
        UUID id = product(OfferCreatesProductIT.gtin(), "chemicals-cleaning");
        publish(id).andExpect(status().isPaymentRequired()).andExpect(jsonPath("$.code").value("MODULE_NOT_ENABLED"))
                .andExpect(jsonPath("$.module").value("MARKET"));
    }

    @Test
    void publishRequiresSellCapabilityAndOwnProduct() throws Exception {
        companyWithMarket(true);
        UUID id = product(OfferCreatesProductIT.gtin(), "chemicals-cleaning");
        mvc.perform(as(post("/api/v1/inventory/products/{id}/publish", id), company, ROLES, "BUY").content(PUBLISH))
                .andExpect(status().isForbidden());
        mvc.perform(seller(post("/api/v1/inventory/products/{id}/publish", id)).content(PUBLISH))
                .andExpect(status().isNotFound());
    }

    @Test
    void warehouseOperatorCannotPublish() throws Exception {
        companyWithMarket(true);
        UUID id = product(OfferCreatesProductIT.gtin(), "chemicals-cleaning");
        mvc.perform(as(post("/api/v1/inventory/products/{id}/publish", id), company, "WAREHOUSE_OPERATOR", "SELL")
                .content(PUBLISH)).andExpect(status().isForbidden());
    }

    @Test
    void publishCreatesOfferWithProductId() throws Exception {
        companyWithMarket(true);
        UUID id = product(OfferCreatesProductIT.gtin(), "chemicals-cleaning");
        JsonNode r = publishOk(id);
        assertThat(r.get("offerId").asString()).isEqualTo(id.toString());

        Map<String, Object> offer = jdbc.queryForMap("SELECT * FROM offers WHERE id = ?", id);
        assertThat(offer.get("seller_company_id")).isEqualTo(company);
        assertThat(offer.get("moq")).isEqualTo(2);
        assertThat(offer.get("multiple")).isEqualTo(2);
        assertThat(offer.get("lead_time_days")).isEqualTo(5);
        assertThat(offer.get("net_price").toString()).isEqualTo("12.90");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM products WHERE company_id = ?", Long.class, company))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT payload->'payload'->>'published' FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'ProductUpserted' ORDER BY seq DESC LIMIT 1""",
                String.class, id)).isEqualTo("true");
        mvc.perform(as(get("/api/v1/inventory/products/{id}", id))).andExpect(status().isOk())
                .andExpect(jsonPath("$.published").value(true));
    }

    @Test
    void republishAfterArchiveReusesOfferRow() throws Exception {
        companyWithMarket(true);
        UUID id = product(OfferCreatesProductIT.gtin(), "chemicals-cleaning");
        JsonNode first = publishOk(id);
        mvc.perform(moderator(post("/api/v1/catalog/proposals/{id}/reject", first.get("proposalId").asString()))
                        .content(OfferCreatesProductIT.write(Map.of("reason", "INCOMPLETE", "comment", "x"))))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM offers WHERE id = ?", String.class, id))
                .isEqualTo("ARCHIVED");

        JsonNode second = publishOk(id);
        assertThat(second.get("offerId").asString()).isEqualTo(id.toString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM offers WHERE seller_company_id = ?", Long.class, company))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM offers WHERE id = ?", String.class, id))
                .isNotEqualTo("ARCHIVED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM products WHERE company_id = ?", Long.class, company))
                .isEqualTo(1);
    }

    @Test
    void republishAfterSellerArchivedOfferOnLiveMasterReusesRow() throws Exception {
        companyWithMarket(true);
        UUID id = product(OfferCreatesProductIT.gtin(), "chemicals-cleaning");
        publishOk(id);
        mvc.perform(as(post("/api/v1/seller/offers/{id}/archive", id))).andExpect(status().isOk());

        // the card of this GTIN is live (provisional), so the second publication is an offer on it
        JsonNode second = publishOk(id);
        assertThat(second.get("offerId").asString()).isEqualTo(id.toString());
        assertThat(second.get("outcome").asString()).isEqualTo("AUTO_LINKED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM offers WHERE seller_company_id = ?", Long.class, company))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM offers WHERE id = ?", String.class, id))
                .isEqualTo("ACTIVE");
    }

    @Test
    void archivedOfferKeepsStock() throws Exception {
        companyWithMarket(true);
        UUID id = product(OfferCreatesProductIT.gtin(), "chemicals-cleaning");
        JsonNode r = publishOk(id);
        UUID warehouse = jdbc.queryForObject("SELECT id FROM warehouses LIMIT 1", UUID.class);
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received,
                                     on_hand, unit_cost)
                VALUES (?, ?, ?, ?, 'B-KEEP', now(), 40, 40, 3.00)""", UUID.randomUUID(), company, id, warehouse);

        mvc.perform(moderator(post("/api/v1/catalog/proposals/{id}/reject", r.get("proposalId").asString()))
                        .content(OfferCreatesProductIT.write(Map.of("reason", "INCOMPLETE", "comment", "x"))))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM offers WHERE id = ?", String.class, id))
                .isEqualTo("ARCHIVED");
        assertThat(jdbc.queryForObject("SELECT SUM(on_hand) FROM batches WHERE offer_id = ?", Long.class, id))
                .isEqualTo(40L);
        assertThat(jdbc.queryForObject("SELECT status FROM products WHERE id = ?", String.class, id))
                .isEqualTo("ACTIVE");
    }
}
