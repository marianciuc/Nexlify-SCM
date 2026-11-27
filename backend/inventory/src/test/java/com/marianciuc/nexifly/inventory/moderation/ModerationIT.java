package com.marianciuc.nexifly.inventory.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** Master-catalog proposals, moderation, attributes, duplicates and admin products against the local seed. */
class ModerationIT extends IntegrationTestBase {

    private static final String FOLIA_01 = "20000000-0000-0000-0000-000000000001";
    private static final String GLOVES_M = "20000000-0000-0000-0000-000000000005";
    private static final String KARTON_03 = "20000000-0000-0000-0000-000000000003";

    @Autowired
    private JdbcTemplate jdbc;

    // ------------------------------------------------------------------ seller: search

    @Test
    void searchFindsExactGtinAndSimilarNames() throws Exception {
        JsonNode body = json(mvc.perform(seller(get("/api/v1/catalog/master/search")
                        .param("gtin", "5901234123457").param("q", "Folia stretch 23")))
                .andExpect(status().isOk()).andReturn());
        assertThat(keys(body)).containsExactlyInAnyOrder("query", "exact", "similar");
        assertThat(keys(body.get("query"))).containsExactlyInAnyOrder("gtin", "name");
        assertThat(body.get("exact").get("exact").asBoolean()).isTrue();
        assertThat(body.get("exact").get("similarity").asDouble()).isEqualTo(1.0);
        JsonNode product = body.get("exact").get("product");
        assertThat(product.get("id").asString()).isEqualTo(FOLIA_01);
        assertThat(keys(product)).containsExactlyInAnyOrder("id", "name", "brand", "gtin", "category", "unit", "pallet",
                "sellers", "fromPrice", "status", "verified", "attributes");
        assertThat(body.get("similar").isArray()).isTrue();
        assertThat(body.get("similar").size()).isPositive();
        for (JsonNode m : body.get("similar")) {
            assertThat(m.get("product").get("id").asString()).isNotEqualTo(FOLIA_01);
            assertThat(m.get("exact").asBoolean()).isFalse();
        }
    }

    // ------------------------------------------------------------------ seller: submit

    @Test
    void proposalWithoutCloseMatchCreatesProvisionalProduct() throws Exception {
        String gtin = newGtin();
        JsonNode result = submitProposal(seller(post("/api/v1/catalog/proposals")),
                draft("Klej montażowy Zeta " + gtin, gtin, "Chemia profesjonalna › Środki czyszczące", sku()), 201);
        assertThat(keys(result)).containsExactlyInAnyOrder("outcome", "proposalId", "offerId", "receiptDraft");
        assertThat(result.get("outcome").asString()).isEqualTo("PROVISIONAL_CREATED");
        assertThat(result.get("receiptDraft").isNull()).isTrue();
        String proposalId = result.get("proposalId").asString();

        JsonNode mine = json(mvc.perform(seller(get("/api/v1/catalog/proposals/mine"))).andExpect(status().isOk())
                .andReturn());
        JsonNode row = find(mine, proposalId);
        assertThat(keys(row)).containsExactlyInAnyOrder("id", "productName", "gtin", "status", "submittedAt",
                "expiresAt", "linkedProductName", "rejectReason", "draft", "history");
        assertThat(row.get("status").asString()).isEqualTo("PROVISIONAL_CREATED");
        assertThat(row.get("expiresAt").isNull()).isFalse();
        assertThat(row.get("draft").get("offer").get("sku").asString()).isNotBlank();
        assertThat(row.get("history").size()).isEqualTo(2);
        assertThat(row.get("history").get(1).get("event").asString()).isEqualTo("provisional");

        String offerStatus = jdbc.queryForObject("SELECT status FROM offers WHERE id = ?::uuid", String.class,
                result.get("offerId").asString());
        assertThat(offerStatus).isEqualTo("ACTIVE");
        Integer events = jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ?::uuid "
                + "AND event_type IN ('ProductProposed', 'ProductProposalDecided')", Integer.class, proposalId);
        assertThat(events).isEqualTo(2);
    }

    @Test
    void proposalRejectsInvalidAndExistingGtin() throws Exception {
        mvc.perform(seller(post("/api/v1/catalog/proposals"))
                        .content(write(draft("Produkt X", "5901234567029", "Środki czyszczące", sku()))))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("GTIN_INVALID"));
        mvc.perform(seller(post("/api/v1/catalog/proposals"))
                        .content(write(draft("Produkt Y", "5901234123457", "Środki czyszczące", sku()))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GTIN_EXISTS"));
    }

    @Test
    void offerOnExistingProductAutoLinksAndSecondOfferConflicts() throws Exception {
        String gtin = newGtin();
        JsonNode created = submitProposal(as(post("/api/v1/catalog/proposals"), MEGA, "SALES_MANAGER", "BUY,SELL"),
                draft("Ręcznik papierowy Omega " + gtin, gtin, "Opakowania › Zabezpieczenia", sku()), 201);
        String masterId = jdbc.queryForObject("SELECT master_product_id::text FROM product_proposals WHERE id = ?::uuid",
                String.class, created.get("proposalId").asString());

        Map<String, Object> offerDraft = draft("ignored", "", "", sku());
        offerDraft.put("mode", "offer");
        Map<String, Object> master = new LinkedHashMap<>();
        master.put("id", masterId);
        master.put("name", "Ręcznik papierowy Omega");
        master.put("brand", "Testowa");
        master.put("gtin", gtin);
        master.put("category", "Opakowania › Zabezpieczenia");
        master.put("unit", "szt.");
        master.put("pallet", "");
        master.put("sellers", 1);
        master.put("fromPrice", "12.90");
        master.put("status", "PROVISIONAL");
        master.put("verified", false);
        master.put("attributes", Map.of());
        offerDraft.put("masterProduct", master);
        JsonNode linked = submitProposal(seller(post("/api/v1/seller/offers")), offerDraft, 201);
        assertThat(linked.get("outcome").asString()).isEqualTo("AUTO_LINKED");

        JsonNode mine = json(mvc.perform(seller(get("/api/v1/catalog/proposals/mine"))).andReturn());
        JsonNode row = find(mine, linked.get("proposalId").asString());
        assertThat(row.get("status").asString()).isEqualTo("LINKED");
        assertThat(row.get("linkedProductName").asString()).startsWith("Ręcznik papierowy Omega");

        offerDraft.put("offer", Map.of("sku", sku(), "batchPolicy", "FEFO", "moq", 1, "multiple", 1,
                "warehouseId", ""));
        mvc.perform(seller(post("/api/v1/seller/offers")).content(write(offerDraft)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("OFFER_EXISTS"));
    }

    @Test
    void marginBelowFivePercentIsRejectedWithViolations() throws Exception {
        String gtin = newGtin();
        Map<String, Object> d = draft("Środek testowy marża " + gtin, gtin, "Środki czyszczące", sku());
        d.put("price", Map.of("mode", "manual", "netPrice", "10.00", "unitCost", "9.80", "markupPct", "",
                "tiers", List.of(Map.of("minQty", 1, "unitPrice", "10.00"))));
        JsonNode error = json(mvc.perform(seller(post("/api/v1/catalog/proposals")).content(write(d)))
                .andExpect(status().isUnprocessableContent()).andReturn());
        assertThat(error.get("code").asString()).isEqualTo("MARGIN_BELOW_MIN");
        JsonNode violations = JsonText.mapper().readTree(error.get("detail").asString());
        assertThat(keys(violations.get(0))).containsExactlyInAnyOrder("offerId", "productName", "marginPct", "minPrice");
        assertThat(violations.get(0).get("minPrice").asString()).isEqualTo("10.32");
    }

    // ------------------------------------------------------------------ moderation

    @Test
    void moderationQueueAndStatsHaveTheAdminShape() throws Exception {
        JsonNode queue = json(mvc.perform(moderator(get("/api/v1/catalog/proposals"))).andExpect(status().isOk())
                .andReturn());
        assertThat(queue.isArray()).isTrue();
        assertThat(queue.size()).isGreaterThanOrEqualTo(5);
        Set<String> statuses = new HashSet<>();
        for (JsonNode p : queue) {
            statuses.add(p.get("status").asString());
            assertThat(keys(p)).contains("id", "name", "gtin", "sellerName", "sellerScore", "status", "duplicateScore",
                    "salesCount", "activeOffers", "ordersInProgress", "onSaleSince", "submittedAt", "slaDueAt", "brand",
                    "categoryId", "categoryPath", "unit", "palletQty", "sdsAttached", "attributes", "candidates",
                    "photos", "resolution");
            assertThat(keys(p.get("attributes"))).containsExactlyInAnyOrder("volumeL", "ph", "weightKg");
        }
        assertThat(statuses).isSubsetOf("IN_REVIEW", "PROVISIONAL_CREATED", "APPROVED", "LINKED", "REJECTED")
                .contains("IN_REVIEW", "PROVISIONAL_CREATED", "REJECTED");

        JsonNode seeded = find(queue, "61000000-0000-0000-0000-000000000002");
        JsonNode candidate = seeded.get("candidates").get(0);
        assertThat(keys(candidate)).contains("productId", "name", "gtin", "similarity", "attributes");

        JsonNode stats = json(mvc.perform(moderator(get("/api/v1/catalog/proposals/stats"))).andExpect(status().isOk())
                .andReturn());
        assertThat(keys(stats)).containsExactlyInAnyOrder("inQueue", "provisionalOnSale", "duplicates", "overdue",
                "approved7d", "linked7d");
        assertThat(stats.get("inQueue").asInt()).isGreaterThanOrEqualTo(3);

        mvc.perform(buyer(get("/api/v1/catalog/proposals"))).andExpect(status().isForbidden());
        mvc.perform(moderator(get("/api/v1/catalog/proposals/{id}", UUID.randomUUID())))
                .andExpect(status().isNotFound());
    }

    @Test
    void approveActivatesTheProvisionalProduct() throws Exception {
        String gtin = newGtin();
        JsonNode created = submitProposal(seller(post("/api/v1/catalog/proposals")),
                draft("Odtłuszczacz Kappa " + gtin, gtin, "Środki czyszczące", sku()), 201);
        String id = created.get("proposalId").asString();
        Map<String, Object> body = Map.of("name", "Odtłuszczacz Kappa 2 l", "categoryId", "chemicals-degreasers",
                "attributes", Map.of("volumeL", "2"));
        JsonNode approved = json(mvc.perform(moderator(post("/api/v1/catalog/proposals/{id}/approve", id))
                .content(write(body))).andExpect(status().isOk()).andReturn());
        assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
        assertThat(approved.get("name").asString()).isEqualTo("Odtłuszczacz Kappa 2 l");
        assertThat(approved.get("categoryId").asString()).isEqualTo("chemicals-degreasers");
        assertThat(approved.get("categoryPath").get(1).asString()).isEqualTo("Odtłuszczacze");
        assertThat(approved.get("attributes").get("volumeL").asString()).isEqualTo("2");
        assertThat(approved.get("resolution").get("decidedAt").asString()).isNotBlank();

        String masterId = jdbc.queryForObject("SELECT master_product_id::text FROM product_proposals WHERE id = ?::uuid",
                String.class, id);
        mvc.perform(moderator(get("/api/v1/catalog/products/{id}", masterId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.volumeL").value(2.0));

        mvc.perform(moderator(post("/api/v1/catalog/proposals/{id}/approve", id)).content(write(body)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROPOSAL_ALREADY_DECIDED"));
    }

    @Test
    void likelyDuplicateGoesToReviewAndLinkRepointsTheOffer() throws Exception {
        String gtin = newGtin();
        JsonNode created = submitProposal(as(post("/api/v1/catalog/proposals"), MEGA, "SALES_MANAGER", "BUY,SELL"),
                draft("Rękawice nitrylowe M, 100 szt.", gtin, "BHP › Rękawice", sku(), "SafeHand"), 201);
        assertThat(created.get("outcome").asString()).isEqualTo("IN_REVIEW");
        String id = created.get("proposalId").asString();
        String offerId = created.get("offerId").asString();
        assertThat(jdbc.queryForObject("SELECT status FROM offers WHERE id = ?::uuid", String.class, offerId))
                .isEqualTo("DRAFT");

        JsonNode view = json(mvc.perform(moderator(get("/api/v1/catalog/proposals/{id}", id))).andReturn());
        assertThat(view.get("duplicateScore").asDouble()).isGreaterThanOrEqualTo(0.9);
        assertThat(view.get("candidates").get(0).get("productId").asString()).isEqualTo(GLOVES_M);

        String ownMaster = jdbc.queryForObject("SELECT master_product_id::text FROM product_proposals WHERE id = ?::uuid",
                String.class, id);
        mvc.perform(moderator(post("/api/v1/catalog/proposals/{id}/link", id))
                        .content(write(Map.of("masterProductId", ownMaster))))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MERGE_CYCLE"));

        JsonNode linked = json(mvc.perform(moderator(post("/api/v1/catalog/proposals/{id}/link", id))
                .content(write(Map.of("masterProductId", GLOVES_M)))).andExpect(status().isOk()).andReturn());
        assertThat(linked.get("status").asString()).isEqualTo("LINKED");
        assertThat(linked.get("resolution").get("linkedProductId").asString()).isEqualTo(GLOVES_M);
        Map<String, Object> offer = jdbc.queryForMap("SELECT status, master_product_id::text AS mp FROM offers "
                + "WHERE id = ?::uuid", offerId);
        assertThat(offer).containsEntry("status", "ACTIVE").containsEntry("mp", GLOVES_M);
        assertThat(jdbc.queryForObject("SELECT status FROM master_products WHERE id = ?::uuid", String.class, ownMaster))
                .isEqualTo("MERGED");

        JsonNode mine = json(mvc.perform(as(get("/api/v1/catalog/proposals/mine"), MEGA, "SALES_MANAGER", "BUY,SELL"))
                .andReturn());
        assertThat(find(mine, id).get("linkedProductName").asString()).isEqualTo("Rękawice nitrylowe M, 100 szt.");
    }

    @Test
    void rejectArchivesTheOfferAndAllowsResubmission() throws Exception {
        String gtin = newGtin();
        String sku = sku();
        JsonNode created = submitProposal(seller(post("/api/v1/catalog/proposals")),
                draft("Płyn Lambda " + gtin, gtin, "Środki czyszczące", sku), 201);
        String id = created.get("proposalId").asString();
        String offerId = created.get("offerId").asString();

        mvc.perform(moderator(post("/api/v1/catalog/proposals/{id}/reject", id))
                        .content(write(Map.of("reason", "NOPE", "comment", ""))))
                .andExpect(status().isUnprocessableContent());
        JsonNode rejected = json(mvc.perform(moderator(post("/api/v1/catalog/proposals/{id}/reject", id))
                        .content(write(Map.of("reason", "INCOMPLETE", "comment", "brak SDS"))))
                .andExpect(status().isOk()).andReturn());
        assertThat(rejected.get("status").asString()).isEqualTo("REJECTED");
        assertThat(rejected.get("resolution").get("reason").asString()).isEqualTo("INCOMPLETE");
        assertThat(jdbc.queryForObject("SELECT status FROM offers WHERE id = ?::uuid", String.class, offerId))
                .isEqualTo("ARCHIVED");

        JsonNode mine = json(mvc.perform(seller(get("/api/v1/catalog/proposals/mine"))).andReturn());
        assertThat(find(mine, id).get("rejectReason").asString()).isEqualTo("brak SDS");

        // "Popraw i wyślij ponownie": same SKU, same GTIN (the rejected card released it) → offer re-used.
        JsonNode again = submitProposal(seller(post("/api/v1/catalog/proposals")),
                draft("Płyn Lambda poprawiony " + gtin, gtin, "Środki czyszczące", sku), 201);
        assertThat(again.get("offerId").asString()).isEqualTo(offerId);
    }

    // ------------------------------------------------------------------ categories & attributes

    @Test
    void categoriesAndAttributes() throws Exception {
        JsonNode leaves = json(mvc.perform(seller(get("/api/v1/catalog/categories/leaves"))).andExpect(status().isOk())
                .andReturn());
        assertThat(keys(leaves.get(0))).containsExactlyInAnyOrder("id", "path");
        assertThat(ids(leaves)).contains("chemicals-cleaning", "safety-gloves").doesNotContain("chemicals");

        JsonNode cats = json(mvc.perform(moderator(get("/api/v1/catalog/categories"))).andExpect(status().isOk())
                .andReturn());
        assertThat(keys(cats.get(0))).containsExactlyInAnyOrder("id", "name", "inheritedAttributes", "productCount");
        assertThat(find(cats, "safety-gloves").get("inheritedAttributes").asInt()).isEqualTo(3);

        JsonNode counts = json(mvc.perform(moderator(get("/api/v1/catalog/categories/attribute-counts")))
                .andExpect(status().isOk()).andReturn());
        assertThat(counts.get("chemicals").asInt()).isGreaterThanOrEqualTo(5);

        Map<String, Object> dup = attribute("pojemność", "NUMBER_UNIT", List.of());
        mvc.perform(moderator(post("/api/v1/catalog/categories/chemicals/attributes")).content(write(dup)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ATTRIBUTE_EXISTS"));

        String name = "Twardość " + UUID.randomUUID().toString().substring(0, 6);
        JsonNode createdAttr = json(mvc.perform(moderator(post("/api/v1/catalog/categories/chemicals/attributes"))
                        .content(write(attribute(name, "LIST", List.of("miękka", "twarda")))))
                .andExpect(status().isCreated()).andReturn());
        assertThat(keys(createdAttr)).containsExactlyInAnyOrder("id", "categoryId", "name", "type", "unit", "required",
                "filterable", "values");
        assertThat(createdAttr.get("values").size()).isEqualTo(2);
        String attrId = createdAttr.get("id").asString();

        mvc.perform(moderator(put("/api/v1/catalog/categories/chemicals/attributes/{id}", attrId))
                        .content(write(attribute("Stężenie", "NUMBER", List.of()))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ATTRIBUTE_EXISTS"));
        mvc.perform(moderator(put("/api/v1/catalog/categories/chemicals/attributes/{id}", attrId))
                        .content(write(attribute(name + " (HB)", "NUMBER", List.of()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.type").value("NUMBER"));
        mvc.perform(moderator(post("/api/v1/catalog/categories/chemicals/attributes")).content(write(dup)))
                .andExpect(status().isConflict());
        mvc.perform(seller(post("/api/v1/catalog/categories/chemicals/attributes"))
                .content(write(attribute("X", "TEXT", List.of())))).andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ duplicates & products

    @Test
    void duplicatePairsMergeAndDismiss() throws Exception {
        JsonNode pairs = json(mvc.perform(moderator(get("/api/v1/catalog/duplicates"))).andExpect(status().isOk())
                .andReturn());
        JsonNode pair = find(pairs, "62000000-0000-0000-0000-000000000003");
        assertThat(keys(pair)).containsExactlyInAnyOrder("id", "score", "status", "categoryId", "detectedAt", "a", "b");
        assertThat(keys(pair.get("a"))).containsExactlyInAnyOrder("productId", "name", "gtin", "brand", "capacity",
                "capacityMl", "categoryName", "photos", "offers", "watchers");

        JsonNode merged = json(mvc.perform(moderator(post("/api/v1/catalog/duplicates/{id}/merge",
                        "62000000-0000-0000-0000-000000000003")).content(write(Map.of("choices", Map.of("name", "A")))))
                .andExpect(status().isOk()).andReturn());
        assertThat(merged.get("status").asString()).isEqualTo("MERGED");
        assertThat(merged.get("b").get("offers").size()).isZero();
        assertThat(merged.get("a").get("productId").asString()).isEqualTo(KARTON_03);
        assertThat(jdbc.queryForObject("SELECT merged_into_id::text FROM master_products WHERE id = ?::uuid",
                String.class, "20000000-0000-0000-0000-000000000103")).isEqualTo(KARTON_03);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = 'MasterProductMerged' "
                + "AND aggregate_id = ?::uuid", Integer.class, "20000000-0000-0000-0000-000000000103")).isEqualTo(1);
        // offerMoves[] name the seller of each moved offer (notification "catalog-merged" recipients)
        List<String> moveSellers = jdbc.queryForList("SELECT m ->> 'sellerCompanyId' FROM outbox_events e, "
                + "jsonb_array_elements(e.payload -> 'payload' -> 'offerMoves') m WHERE e.event_type = 'MasterProductMerged' "
                + "AND e.aggregate_id = ?::uuid", String.class, "20000000-0000-0000-0000-000000000103");
        assertThat(moveSellers).containsExactly("00000000-0000-0000-0000-000000000020");

        mvc.perform(moderator(post("/api/v1/catalog/duplicates/{id}/dismiss", "62000000-0000-0000-0000-000000000002")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DIFFERENT"));
        mvc.perform(moderator(post("/api/v1/catalog/duplicates/{id}/merge", "62000000-0000-0000-0000-000000000002"))
                        .content(write(Map.of("choices", Map.of()))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PAIR_ALREADY_DECIDED"));
    }

    @Test
    void masterProductsAdmin() throws Exception {
        JsonNode list = json(mvc.perform(moderator(get("/api/v1/catalog/products").param("scope", "admin")))
                .andExpect(status().isOk()).andReturn());
        JsonNode folia = find(list, FOLIA_01);
        assertThat(keys(folia)).containsExactlyInAnyOrder("id", "name", "gtin", "brand", "categoryId", "categoryName",
                "volumeL", "application", "status", "phasingOut", "offers", "updatedAt", "brandSynonyms", "history");
        assertThat(folia.get("brandSynonyms").get(0).get("brand").asString()).isEqualTo("Folmax");
        assertThat(keys(folia.get("history").get(0))).contains("id", "kind", "at", "actor");

        String gtin = newGtin();
        JsonNode created = submitProposal(seller(post("/api/v1/catalog/proposals")),
                draft("Środek Sigma " + gtin, gtin, "Środki czyszczące", sku()), 201);
        String masterId = jdbc.queryForObject("SELECT master_product_id::text FROM product_proposals WHERE id = ?::uuid",
                String.class, created.get("proposalId").asString());
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "Środek Sigma 5 l");
        update.put("brand", "Sigma");
        update.put("volumeL", 5);
        update.put("application", "Podłogi");
        mvc.perform(moderator(patch("/api/v1/catalog/products/{id}", masterId)).content(write(update)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Środek Sigma 5 l"))
                .andExpect(jsonPath("$.history[0].kind").value("EDITED"));
        mvc.perform(moderator(post("/api/v1/catalog/products/{id}/discontinue", masterId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISCONTINUED"))
                .andExpect(jsonPath("$.phasingOut").value(true));
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode submitProposal(MockHttpServletRequestBuilder request, Map<String, Object> draft, int expected)
            throws Exception {
        MvcResult r = mvc.perform(request.content(write(draft))).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(expected);
        return json(r);
    }

    private static Map<String, Object> draft(String name, String gtin, String category, String sku) {
        return draft(name, gtin, category, sku, "Testowa");
    }

    private static Map<String, Object> draft(String name, String gtin, String category, String sku, String brand) {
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
        product.put("photos", List.of(Map.of("id", "ph-1", "name", "front.jpg", "size", 1_048_576)));
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("mode", "proposal");
        d.put("masterProduct", null);
        d.put("product", product);
        d.put("offer", Map.of("sku", sku, "batchPolicy", "FEFO", "moq", 1, "multiple", 1, "warehouseId", ""));
        d.put("price", Map.of("mode", "manual", "netPrice", "12.90", "unitCost", "8.00", "markupPct", "",
                "tiers", List.of(Map.of("minQty", 1, "unitPrice", "12.90"), Map.of("minQty", 24, "unitPrice", "12.10"))));
        d.put("stock", Map.of("later", true, "warehouseId", "", "quantity", 0, "batch", "", "expiry", "",
                "location", ""));
        d.put("bestSimilarity", 0.4);
        return d;
    }

    private static Map<String, Object> attribute(String name, String type, List<String> values) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("type", type);
        m.put("unit", null);
        m.put("required", false);
        m.put("filterable", true);
        m.put("values", values);
        return m;
    }

    private static String newGtin() {
        StringBuilder body = new StringBuilder("29");
        for (int i = 0; i < 10; i++) {
            body.append(ThreadLocalRandom.current().nextInt(10));
        }
        return body.toString() + Gtin.checkDigit(body.toString());
    }

    private static String sku() {
        return "T-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private static String write(Object value) {
        return JsonText.mapper().writeValueAsString(value);
    }

    private static JsonNode json(MvcResult result) throws Exception {
        return JsonText.mapper().readTree(result.getResponse().getContentAsString());
    }

    private static Set<String> keys(JsonNode node) {
        Set<String> keys = new HashSet<>();
        node.propertyNames().forEach(keys::add);
        return keys;
    }

    private static List<String> ids(JsonNode array) {
        List<String> ids = new ArrayList<>();
        array.forEach(n -> ids.add(n.get("id").asString()));
        return ids;
    }

    private static JsonNode find(JsonNode array, String id) {
        for (JsonNode n : array) {
            if (id.equals(n.get("id").asString())) {
                return n;
            }
        }
        throw new AssertionError("id " + id + " not found in " + array);
    }
}
