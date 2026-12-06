package com.marianciuc.nexifly.inventory.plan;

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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** Without the MARKET module a seller cannot put an offer on the marketplace by any path. */
class MarketModuleGuardIT extends IntegrationTestBase {

    /** Seeded ACTIVE master product the review proposals are linked to. */
    static final String GLOVES_M = "20000000-0000-0000-0000-000000000005";

    @Autowired
    EntitlementsListener listener;
    @Autowired
    JdbcTemplate jdbc;

    private UUID offer(UUID seller, String status) {
        return PlanTestOffers.offer(jdbc, PlanTestOffers.master(jdbc), seller, status);
    }

    private String offerStatus(String offer) {
        return jdbc.queryForObject("SELECT status FROM offers WHERE id = ?::uuid", String.class, offer);
    }

    private ResultActions sellerCall(UUID company, MockHttpServletRequestBuilder b) throws Exception {
        return mvc.perform(as(b, company, "COMPANY_ADMIN,SALES_MANAGER", "SELL"));
    }

    private static ResultActions expectModuleNotEnabled(ResultActions r) throws Exception {
        return r.andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("MODULE_NOT_ENABLED"))
                .andExpect(jsonPath("$.module").value("MARKET"));
    }

    @Test
    void resumeWithoutMarket_is402_pauseStillWorks_andResumeWorksWithMarket() throws Exception {
        UUID seller = UUID.randomUUID();
        String id = offer(seller, "ACTIVE").toString();

        sellerCall(seller, post("/api/v1/seller/offers/{id}/pause", id)).andExpect(status().isOk());
        assertThat(offerStatus(id)).isEqualTo("PAUSED");
        expectModuleNotEnabled(sellerCall(seller, post("/api/v1/seller/offers/{id}/resume", id)));
        assertThat(offerStatus(id)).isEqualTo("PAUSED");
        sellerCall(seller, post("/api/v1/seller/offers/{id}/archive", id)).andExpect(status().isOk());

        UUID withMarket = UUID.randomUUID();
        listener.onMessage(PlanEvents.magazyn(withMarket, 1, List.of("MARKET")));
        String other = offer(withMarket, "PAUSED").toString();
        sellerCall(withMarket, post("/api/v1/seller/offers/{id}/resume", other)).andExpect(status().isOk());
        assertThat(offerStatus(other)).isEqualTo("ACTIVE");
    }

    @Test
    void submitOfferAndProposalWithoutMarket_are402() throws Exception {
        UUID seller = UUID.randomUUID();
        listener.onMessage(PlanEvents.magazyn(seller, 1, List.of()));

        Map<String, Object> offerDraft = draft("Rękawice testowe " + gtin(), gtin(), "BHP › Rękawice", "Testowa");
        offerDraft.put("mode", "offer");
        offerDraft.put("masterProduct", Map.of("id", GLOVES_M));
        expectModuleNotEnabled(sellerCall(seller, post("/api/v1/seller/offers").content(write(offerDraft))));
        expectModuleNotEnabled(sellerCall(seller, post("/api/v1/catalog/proposals")
                .content(write(draft("Płyn testowy " + gtin(), gtin(), "Środki czyszczące", "Testowa")))));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM offers WHERE seller_company_id = ?", Long.class, seller))
                .isZero();
    }

    @Test
    void importWithoutMarket_is402() throws Exception {
        UUID seller = UUID.randomUUID();
        mvc.perform(put("/api/v1/catalog/offers/by-external/{id}", "IMP-1")
                        .header("Authorization", TestJwts.system())
                        .header("X-Acting-Company-Id", seller.toString())
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                        .content("{\"externalSku\":\"IMP-1\",\"name\":\"Folia\",\"netPrice\":\"22.40\"}"))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("MODULE_NOT_ENABLED"))
                .andExpect(jsonPath("$.module").value("MARKET"));
    }

    @Test
    void moderationOfSellerWithoutMarket_leavesTheOfferPaused() throws Exception {
        UUID seller = UUID.randomUUID();
        listener.onMessage(PlanEvents.magazyn(seller, 1, List.of("MARKET")));
        JsonNode toLink = submitInReview(seller);
        JsonNode toApprove = submitInReview(seller);
        listener.onMessage(PlanEvents.magazyn(seller, 2, List.of()));

        mvc.perform(moderator(post("/api/v1/catalog/proposals/{id}/link", toLink.get("proposalId").asString()))
                        .content(write(Map.of("masterProductId", GLOVES_M))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LINKED"));
        assertThat(offerStatus(toLink.get("offerId").asString())).isEqualTo("PAUSED");

        mvc.perform(moderator(post("/api/v1/catalog/proposals/{id}/approve", toApprove.get("proposalId").asString()))
                        .content(write(Map.of("name", "Plan test approve " + UUID.randomUUID()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
        assertThat(offerStatus(toApprove.get("offerId").asString())).isEqualTo("PAUSED");

        // keep the shared seed clean: these offers sit on GLOVES_M / an approved card other ITs look at
        jdbc.update("UPDATE offers SET status = 'ARCHIVED' WHERE seller_company_id = ?", seller);
    }

    private JsonNode submitInReview(UUID seller) throws Exception {
        String body = sellerCall(seller, post("/api/v1/catalog/proposals")
                .content(write(draft("Rękawice nitrylowe M, 100 szt.", gtin(), "BHP › Rękawice", "SafeHand"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode created = JsonText.mapper().readTree(body);
        assertThat(created.get("outcome").asString()).isEqualTo("IN_REVIEW");
        assertThat(offerStatus(created.get("offerId").asString())).isEqualTo("DRAFT");
        return created;
    }

    private static Map<String, Object> draft(String name, String gtin, String category, String brand) {
        Map<String, Object> product = new LinkedHashMap<>();
        product.put("name", name);
        product.put("brand", brand);
        product.put("gtin", gtin);
        product.put("category", category);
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
        d.put("offer", Map.of("sku", "T-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                "batchPolicy", "FEFO", "moq", 1, "multiple", 1, "warehouseId", ""));
        d.put("price", Map.of("mode", "manual", "netPrice", "12.90", "unitCost", "8.00", "markupPct", "",
                "tiers", List.of(Map.of("minQty", 1, "unitPrice", "12.90"))));
        d.put("stock", Map.of("later", true, "warehouseId", "", "quantity", 0, "batch", "", "expiry", "",
                "location", ""));
        d.put("bestSimilarity", 0.4);
        return d;
    }

    /** Random valid GTIN-13 (prefix 29, in-store range). */
    private static String gtin() {
        StringBuilder body = new StringBuilder("29");
        for (int i = 0; i < 10; i++) {
            body.append(ThreadLocalRandom.current().nextInt(10));
        }
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (body.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return body.toString() + (10 - sum % 10) % 10;
    }

    private static String write(Object value) {
        return JsonText.mapper().writeValueAsString(value);
    }
}
