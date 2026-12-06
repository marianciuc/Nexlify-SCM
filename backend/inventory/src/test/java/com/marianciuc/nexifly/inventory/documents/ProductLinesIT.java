package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.saga.ReservationService;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.Line;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ReserveStock;

import tools.jackson.databind.JsonNode;

/**
 * Stock documents of a warehouse-only company (no seller profile, no offers, plan START): lines resolve the company's
 * products, drafts stay lenient, posting is strict; plus the product movements endpoint.
 */
class ProductLinesIT extends IntegrationTestBase {

    static final String ROLES = "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR";

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ReservationService reservations;

    UUID company;
    String wh;

    @BeforeEach
    void freshCompany() throws Exception {
        company = UUID.randomUUID();
        wh = "PL" + company.toString().substring(0, 6).toUpperCase();
        call(owner(post("/api/v1/warehouses"))
                .content("{\"code\":\"%s\",\"name\":\"Magazyn %s\",\"address\":\"ul. Testowa 1\"}".formatted(wh, wh)),
                status().is2xxSuccessful());
    }

    // ------------------------------------------------------------------ helpers

    MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder b) {
        return as(b, company, ROLES, "");
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID of) {
        return as(b, of, ROLES, "");
    }

    JsonNode call(MockHttpServletRequestBuilder request, ResultMatcher expected) throws Exception {
        String body = mvc.perform(request).andExpect(expected).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return body.isBlank() ? null : JsonText.mapper().readTree(body);
    }

    UUID product(UUID owner, String sku, String name, String gtin) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO products (id, company_id, sku, name, gtin, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, now(), now())""", id, owner, sku, name, gtin);
        return id;
    }

    UUID product(String sku, String name) {
        return product(company, sku, name, null);
    }

    int products(UUID owner) {
        return jdbc.queryForObject("SELECT count(*) FROM products WHERE company_id = ?", Integer.class, owner);
    }

    Map<String, Object> line(UUID productId, String name, String gtin, String batchNo, int qty, String price) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("id", "l1");
        if (productId != null) {
            l.put("productId", productId.toString());
        }
        l.put("productName", name);
        l.put("shortName", name);
        l.put("gtin", gtin);
        l.put("batchNo", batchNo);
        l.put("quantity", qty);
        l.put("price", price);
        return l;
    }

    Map<String, Object> doc(String type, String warehouse, Map<String, Object> line) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("type", type);
        d.put("warehouseCode", warehouse);
        d.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        d.put("lines", List.of(line));
        d.put("costs", List.of());
        if ("PZ".equals(type)) {
            d.put("supplierName", "Dostawca");
            d.put("supplierDocNo", "FV 1");
        }
        return d;
    }

    JsonNode post(String type, Map<String, Object> line, ResultMatcher expected) throws Exception {
        return call(owner(post("/api/v1/inventory/documents")).content(JsonText.write(doc(type, wh, line))), expected);
    }

    int onHand(UUID productId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(on_hand), 0) FROM batches WHERE offer_id = ?", Integer.class,
                productId);
    }

    // ------------------------------------------------------------------ tests

    @Test
    void receivesPzByProductIdWithoutOffer() throws Exception {
        UUID p = product("SKU-A", "Śruba M8");
        JsonNode posted = post("PZ", line(p, "", null, "B-1", 10, "4.50"), status().isOk());
        assertThat(posted.get("status").asString()).isEqualTo("POSTED");
        assertThat(onHand(p)).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT unit_cost FROM products WHERE id = ?", BigDecimal.class, p))
                .isEqualByComparingTo("4.5000");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM offers WHERE id = ?", Integer.class, p)).isZero();
        assertThat(posted.get("lines").get(0).get("productName").asString()).isEqualTo("Śruba M8");
    }

    @Test
    void issuesWzAndRunsStocktake() throws Exception {
        UUID p = product("SKU-B", "Nakrętka M8");
        JsonNode pz = post("PZ", line(p, "", null, "B-2", 10, "2.00"), status().isOk());
        post("WZ", line(p, "", null, "B-2", 4, "0"), status().isOk());
        assertThat(onHand(p)).isEqualTo(6);

        Map<String, Object> start = new LinkedHashMap<>();
        start.put("warehouseCode", wh);
        start.put("zoneId", null);
        start.put("blind", true);
        start.put("counterName", "Ewa Lis");
        JsonNode sheet = call(owner(post("/api/v1/inventory/stocktakes")).content(JsonText.write(start)),
                status().isOk());
        Map<String, Integer> counts = new LinkedHashMap<>();
        sheet.get("lines").forEach(l -> counts.put(l.get("id").asString(), 5));
        assertThat(counts).hasSize(1);
        call(owner(put("/api/v1/inventory/stocktakes/{id}/counts", sheet.get("id").asString()))
                .content(JsonText.write(Map.of("counts", counts))), status().isOk());
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", sheet.get("id").asString())), status().isOk());
        assertThat(onHand(p)).isEqualTo(5);
        assertThat(jdbc.queryForObject("""
                SELECT m.quantity FROM batch_movements m JOIN batches b ON b.id = m.batch_id
                WHERE b.offer_id = ? AND m.document_type = 'INW'""", Integer.class, p)).isEqualTo(-1);

        mvc.perform(owner(get("/api/v1/inventory/documents/{id}/pdf", pz.get("id").asString()))
                .accept(org.springframework.http.MediaType.APPLICATION_PDF)).andExpect(status().isOk());
    }

    @Test
    void matchesBySkuWhenNoProductId() throws Exception {
        UUID p = product("SKU-C", "Podkładka szeroka");
        // neither the name nor a GTIN fits; the SKU typed into the short name does
        Map<String, Object> l = line(null, "Coś innego", null, "B-3", 3, "1.00");
        l.put("shortName", "sku-c");
        post("PZ", l, status().isOk());
        assertThat(onHand(p)).isEqualTo(3);
    }

    @Test
    void unknownProductIs404NotCreated() throws Exception {
        product("SKU-D", "Istniejący");
        int before = products(company);
        JsonNode err = post("PZ", line(null, "Nieistniejący towar", null, "B-4", 1, "1.00"), status().isNotFound());
        assertThat(err.get("code").asString()).isEqualTo("PRODUCT_NOT_FOUND");
        assertThat(products(company)).isEqualTo(before);
    }

    @Test
    void twoProductsSameGtinIs409() throws Exception {
        String gtin = "5901234123457";
        product(company, "SKU-E1", "Dublet jeden", gtin);
        product(company, "SKU-E2", "Dublet dwa", gtin);
        JsonNode err = post("PZ", line(null, "Dublet jeden", gtin, "B-5", 1, "1.00"), status().isConflict());
        assertThat(err.get("code").asString()).isEqualTo("PRODUCT_AMBIGUOUS");
    }

    @Test
    void foreignProductIdIs404() throws Exception {
        UUID foreign = product(UUID.randomUUID(), "SKU-F", "Cudzy", null);
        JsonNode err = post("PZ", line(foreign, "Cudzy", null, "B-6", 1, "1.00"), status().isNotFound());
        assertThat(err.get("code").asString()).isEqualTo("PRODUCT_NOT_FOUND");
        assertThat(onHand(foreign)).isZero();
    }

    @Test
    void archivedProductCannotBeReceived() throws Exception {
        UUID p = product("SKU-G", "Archiwalny");
        jdbc.update("UPDATE products SET status = 'ARCHIVED' WHERE id = ?", p);
        JsonNode err = post("PZ", line(p, "", null, "B-7", 1, "1.00"), status().isNotFound());
        assertThat(err.get("code").asString()).isEqualTo("PRODUCT_NOT_FOUND");
    }

    @Test
    void draftStaysLenient() throws Exception {
        Map<String, Object> d = doc("PZ", wh, line(null, "Jeszcze nieistniejący", null, "", 0, "0"));
        JsonNode saved = call(owner(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(d)),
                status().isOk());
        assertThat(saved.get("status").asString()).isEqualTo("DRAFT");
    }

    @Test
    void lineViewCarriesProductIdForDraftAndPostedDocument() throws Exception {
        UUID p = product("SKU-V", "Podkładka M6");
        Map<String, Object> d = doc("PZ", wh, line(p, "Podkładka M6", null, "B-V", 3, "2.00"));
        JsonNode saved = call(owner(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(d)),
                status().isOk());
        assertThat(saved.get("status").asString()).isEqualTo("DRAFT");
        assertThat(saved.get("lines").get(0).get("productId").asString()).isEqualTo(p.toString());
        String docId = saved.get("id").asString();

        JsonNode detail = call(owner(get("/api/v1/inventory/documents/" + docId)), status().isOk());
        assertThat(detail.get("lines").get(0).get("productId").asString()).isEqualTo(p.toString());
        JsonNode listed = null;
        for (JsonNode n : call(owner(get("/api/v1/inventory/documents")), status().isOk())) {
            if (docId.equals(n.get("id").asString())) {
                listed = n;
            }
        }
        assertThat(listed).isNotNull();
        assertThat(listed.get("lines").get(0).get("productId").asString()).isEqualTo(p.toString());

        d.put("id", docId);
        JsonNode posted = call(owner(post("/api/v1/inventory/documents")).content(JsonText.write(d)),
                status().isOk());
        assertThat(posted.get("status").asString()).isEqualTo("POSTED");
        assertThat(posted.get("lines").get(0).get("productId").asString()).isEqualTo(p.toString());
        JsonNode after = call(owner(get("/api/v1/inventory/documents/" + posted.get("id").asString())),
                status().isOk());
        assertThat(after.get("lines").get(0).get("productId").asString()).isEqualTo(p.toString());
    }

    @Test
    void marketplaceReceiptStillMatchesByName() throws Exception {
        String batchNo = "MKT-" + UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> l = line(null, "Folia stretch 23 µm, 500 mm, 2,4 kg", "5901234123457", batchNo, 5, "3.00");
        l.put("unit", "szt.");
        Map<String, Object> d = doc("PZ", "POZ1", l);
        JsonNode posted = call(warehouse(post("/api/v1/inventory/documents")).content(JsonText.write(d)),
                status().isOk());
        assertThat(posted.get("status").asString()).isEqualTo("POSTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM batches WHERE batch_no = ?", Integer.class, batchNo))
                .isEqualTo(1);
    }

    @Test
    void reservationUsesProductBatchPolicy() {
        UUID seller = UUID.randomUUID();
        UUID wId = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?, ?, 'R1', 'WH')", wId, seller);
        UUID offer = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit_cost, tiers)
                VALUES (?, ?, ?, ?, 'ACTIVE', 10.00, 6.00, '[{"minQty":1,"unitPrice":10.00}]')""",
                offer, UUID.fromString("20000000-0000-0000-0000-000000000001"), seller,
                "SKU-" + offer.toString().substring(0, 8));
        // the offer says FEFO, the product (owner of the policy) says FIFO
        jdbc.update("UPDATE products SET batch_policy = 'FIFO' WHERE id = ?", offer);
        UUID older = batch(seller, offer, wId, "R-OLD", Instant.now().minusSeconds(7200), 120);
        UUID newer = batch(seller, offer, wId, "R-NEW", Instant.now().minusSeconds(3600), 30);
        UUID order = UUID.randomUUID();
        reservations.reserve(new ReserveStock(order, "ZAM/R/1", seller, UUID.randomUUID(),
                List.of(new Line(offer, null, "SKU", 1)), null, Instant.now().plusSeconds(3600), List.of()));
        List<UUID> picked = jdbc.queryForList("""
                SELECT rl.batch_id FROM reservation_lines rl JOIN reservations r ON r.id = rl.reservation_id
                WHERE r.order_id = ?""", UUID.class, order);
        assertThat(picked).containsExactly(older);
        assertThat(newer).isNotEqualTo(older);
    }

    UUID batch(UUID seller, UUID offer, UUID warehouse, String no, Instant receivedAt, int expiresInDays) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received,
                                     on_hand, unit_cost, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, 10, 10, 6.50, ?)""", id, seller, offer, warehouse, no,
                java.sql.Timestamp.from(receivedAt), java.sql.Date.valueOf(LocalDate.now().plusDays(expiresInDays)));
        return id;
    }

    @Test
    void movementsListReceiptIssueAndStocktake() throws Exception {
        UUID p = product("SKU-M", "Ruchomy");
        post("PZ", line(p, "", null, "B-M", 10, "2.00"), status().isOk());
        post("WZ", line(p, "", null, "B-M", 4, "0"), status().isOk());
        Map<String, Object> start = new LinkedHashMap<>();
        start.put("warehouseCode", wh);
        start.put("blind", true);
        start.put("counterName", "Ewa Lis");
        JsonNode sheet = call(owner(post("/api/v1/inventory/stocktakes")).content(JsonText.write(start)),
                status().isOk());
        Map<String, Integer> counts = new LinkedHashMap<>();
        sheet.get("lines").forEach(l -> counts.put(l.get("id").asString(), 5));
        call(owner(put("/api/v1/inventory/stocktakes/{id}/counts", sheet.get("id").asString()))
                .content(JsonText.write(Map.of("counts", counts))), status().isOk());
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", sheet.get("id").asString())), status().isOk());

        JsonNode page = call(owner(get("/api/v1/inventory/products/{id}/movements", p)), status().isOk());
        JsonNode rows = page.get("content");
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).get("documentType").asString()).isEqualTo("INW");
        assertThat(rows.get(0).get("quantity").asInt()).isEqualTo(-1);
        assertThat(rows.get(1).get("documentType").asString()).isEqualTo("WZ");
        assertThat(rows.get(1).get("quantity").asInt()).isEqualTo(-4);
        assertThat(rows.get(2).get("documentType").asString()).isEqualTo("PZ");
        assertThat(rows.get(2).get("quantity").asInt()).isEqualTo(10);
        assertThat(rows.get(2).get("documentNumber").asString()).startsWith("PZ/");
        assertThat(rows.get(2).get("warehouseCode").asString()).isEqualTo(wh);
        assertThat(rows.get(2).get("batchNo").asString()).isEqualTo("B-M");
        assertThat(rows.get(2).get("kind").asString()).isEqualTo("RECEIPT");
        assertThat(rows.get(1).get("kind").asString()).isEqualTo("ISSUE");
        assertThat(rows.get(0).get("kind").asString()).isEqualTo("STOCKTAKE");
        // who posted the document of each movement: the document's posted_by (a user id)
        for (JsonNode row : rows) {
            String posted = jdbc.queryForObject("SELECT posted_by FROM stock_documents WHERE number = ?", String.class,
                    row.get("documentNumber").asString());
            assertThat(posted).isNotBlank();
            assertThat(row.get("actor").asString()).isEqualTo(posted);
        }

        JsonNode filtered = call(owner(get("/api/v1/inventory/products/{id}/movements", p)
                .param("from", LocalDate.now(NexlifyTime.ZONE).plusDays(1).toString())), status().isOk());
        assertThat(filtered.get("content")).isEmpty();

        // another company's product is a 404
        call(as(get("/api/v1/inventory/products/{id}/movements", p), UUID.randomUUID()), status().isNotFound());
    }
}
