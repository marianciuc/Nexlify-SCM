package com.marianciuc.nexifly.inventory.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.ObjectMapper;

/** Product lifecycle guards (base unit, archive, restore, SKU mirror) and the role sets of the product endpoints. */
class ProductLifecycleIT extends IntegrationTestBase {

    static final UUID MASTER = UUID.fromString("20000000-0000-0000-0000-000000000001");

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper json;

    UUID company;

    @BeforeEach
    void freshCompany() {
        company = UUID.randomUUID();
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String roles) {
        return as(b, company, roles, "SELL");
    }

    MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder b) {
        return as(b, "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR");
    }

    static String body(String sku, String name, String unit) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\"" + (unit == null ? "" : ",\"baseUnit\":\"" + unit + "\"")
                + "}";
    }

    UUID create(String sku) throws Exception {
        String res = mvc.perform(admin(post("/api/v1/inventory/products")).content(body(sku, "Produkt " + sku, null)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(res).get("id").asString());
    }

    UUID warehouse() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?, ?, ?, 'Magazyn')", id, company,
                "L" + id.toString().substring(0, 5).toUpperCase());
        return id;
    }

    void batch(UUID product, UUID warehouse, int onHand) {
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received, on_hand)
                VALUES (?, ?, ?, ?, ?, now(), 5, ?)""", UUID.randomUUID(), company, product, warehouse,
                "B" + UUID.randomUUID().toString().substring(0, 6), onHand);
    }

    String unitOf(UUID product) {
        return jdbc.queryForObject("SELECT base_unit FROM products WHERE id = ?", String.class, product);
    }

    // ------------------------------------------------------------------ I2 base unit

    @Test
    void baseUnitOfAProductWithABatchRowCannotChange() throws Exception {
        UUID id = create("U-1");
        batch(id, warehouse(), 0); // fully consumed: the history is still in the old unit
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", id)).content(body("U-1", "Produkt U-1", "kg")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRODUCT_HAS_STOCK"));
        assertThat(unitOf(id)).isEqualTo("szt");
    }

    @Test
    void baseUnitOfAProductWithAPostedDocumentLineCannotChange() throws Exception {
        UUID id = create("U-2");
        UUID wh = warehouse();
        UUID doc = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO stock_documents (id, owner_company_id, type, number, status, warehouse_id, doc_date,
                    created_by, created_at) VALUES (?, ?, 'PZ', ?, 'POSTED', ?, current_date, 'x', now())""", doc, company,
                "PZ/" + doc, wh);
        jdbc.update("INSERT INTO stock_document_lines (id, document_id, line_no, line_key, offer_id, quantity) "
                + "VALUES (?, ?, 1, 'l1', ?, 3)", UUID.randomUUID(), doc, id);
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", id)).content(body("U-2", "Produkt U-2", "kg")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRODUCT_HAS_STOCK"));
        assertThat(unitOf(id)).isEqualTo("szt");
    }

    @Test
    void baseUnitChangesWithoutStockAndOtherFieldsChangeWithStock() throws Exception {
        UUID free = create("U-3");
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", free)).content(body("U-3", "Produkt U-3", "kg")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.baseUnit").value("kg"));
        UUID stocked = create("U-4");
        batch(stocked, warehouse(), 5);
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", stocked)).content(body("U-4", "Nowa nazwa", "szt")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Nowa nazwa"));
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", stocked)).content(body("U-4", "Nowa nazwa", null)))
                .andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ I3 archive / restore

    UUID offerOf(UUID product, String status) {
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, unit, net_price, unit_cost)
                VALUES (?, ?, ?, (SELECT sku FROM products WHERE id = ?), ?, 'szt.', 20.00, 0)""", product, MASTER,
                company, product, status);
        return product;
    }

    @Test
    void archiveOfAPublishedProductIs409AndPassesOnceTheOfferIsArchived() throws Exception {
        UUID id = create("A-1");
        offerOf(id, "ACTIVE");
        mvc.perform(admin(post("/api/v1/inventory/products/{id}/archive", id)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRODUCT_PUBLISHED"));
        assertThat(jdbc.queryForObject("SELECT status FROM products WHERE id = ?", String.class, id)).isEqualTo("ACTIVE");
        jdbc.update("UPDATE offers SET status = 'ARCHIVED' WHERE id = ?", id);
        mvc.perform(admin(post("/api/v1/inventory/products/{id}/archive", id)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ARCHIVED"));
    }

    @Test
    void archiveWhileATransferOfTheProductIsInTransitIs409() throws Exception {
        UUID id = create("A-2");
        UUID from = warehouse();
        UUID to = warehouse();
        jdbc.update("""
                INSERT INTO stock_transfers (id, owner_company_id, number, from_warehouse_id, to_warehouse_id, offer_id,
                    product_name, quantity, status, price_net, unit_cost_before, unit_cost_after, created_at, created_by,
                    updated_at) VALUES (?, ?, ?, ?, ?, ?, 'x', 3, 'IN_TRANSIT', 0, 0, 0, now(), 'x', now())""",
                UUID.randomUUID(), company, "MM-" + id.toString().substring(0, 8), from, to, id);
        mvc.perform(admin(post("/api/v1/inventory/products/{id}/archive", id)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRODUCT_HAS_STOCK"));
        jdbc.update("UPDATE stock_transfers SET status = 'RECEIVED' WHERE offer_id = ?", id);
        mvc.perform(admin(post("/api/v1/inventory/products/{id}/archive", id))).andExpect(status().isOk());
    }

    @Test
    void restoreBringsAnArchivedProductBackAndEmitsTheProductEvent() throws Exception {
        UUID id = create("R-1");
        mvc.perform(admin(post("/api/v1/inventory/products/{id}/archive", id))).andExpect(status().isOk());
        long before = upserts(id);
        mvc.perform(admin(post("/api/v1/inventory/products/{id}/restore", id)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        assertThat(unitStatus(id)).isEqualTo("ACTIVE");
        assertThat(upserts(id)).isEqualTo(before + 1);
        assertThat(jdbc.queryForObject("""
                SELECT payload->'payload'->>'status' FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'ProductUpserted' ORDER BY seq DESC LIMIT 1""", String.class, id))
                .isEqualTo("ACTIVE");
        // restoring an active product is a no-op
        mvc.perform(admin(post("/api/v1/inventory/products/{id}/restore", id))).andExpect(status().isOk());
        assertThat(upserts(id)).isEqualTo(before + 1);
    }

    @Test
    void restoreIsRefusedWhenAnotherActiveProductTookTheGtin() throws Exception {
        String gtin = "5901234123457";
        String a = json.readTree(mvc.perform(admin(post("/api/v1/inventory/products"))
                .content("{\"sku\":\"G-1\",\"name\":\"A\",\"gtin\":\"" + gtin + "\"}")).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("id").asString();
        mvc.perform(admin(post("/api/v1/inventory/products/{id}/archive", a))).andExpect(status().isOk());
        mvc.perform(admin(post("/api/v1/inventory/products")).content("{\"sku\":\"G-2\",\"name\":\"B\",\"gtin\":\"" + gtin
                + "\"}")).andExpect(status().isCreated());
        mvc.perform(admin(post("/api/v1/inventory/products/{id}/restore", a)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRODUCT_GTIN_EXISTS"));
    }

    @Test
    void restoreOfAForeignProductIs404() throws Exception {
        UUID id = create("R-2");
        mvc.perform(as(post("/api/v1/inventory/products/{id}/restore", id), UUID.randomUUID(),
                "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR", "SELL")).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ M6 SKU mirror event

    long upserts(UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'ProductUpserted'",
                Long.class, id);
    }

    String unitStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM products WHERE id = ?", String.class, id);
    }

    long offerEvents(UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'OfferUpserted'",
                Long.class, id);
    }

    @Test
    void skuChangeRepublishesTheLiveOfferOnly() throws Exception {
        UUID live = create("S-1");
        offerOf(live, "ACTIVE");
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", live)).content(body("S-1B", "Produkt S-1", null)))
                .andExpect(status().isOk());
        assertThat(offerEvents(live)).isEqualTo(1);
        // same SKU again: nothing to announce
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", live)).content(body("S-1B", "Inna nazwa", null)))
                .andExpect(status().isOk());
        assertThat(offerEvents(live)).isEqualTo(1);

        UUID dead = create("S-2");
        offerOf(dead, "ARCHIVED");
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", dead)).content(body("S-2B", "Produkt S-2", null)))
                .andExpect(status().isOk());
        assertThat(offerEvents(dead)).isZero();

        UUID none = create("S-3");
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", none)).content(body("S-3B", "Produkt S-3", null)))
                .andExpect(status().isOk());
        assertThat(offerEvents(none)).isZero();
    }

    // ------------------------------------------------------------------ I5 roles

    @Test
    void salesManagerAndFinanceReadProductsButDoNotWrite() throws Exception {
        UUID id = create("P-1");
        for (String role : new String[] {"SALES_MANAGER", "COMPANY_FINANCE"}) {
            mvc.perform(as(get("/api/v1/inventory/products"), role)).andExpect(status().isOk());
            mvc.perform(as(get("/api/v1/inventory/products/{id}", id), role)).andExpect(status().isOk());
            mvc.perform(as(post("/api/v1/inventory/products"), role).content(body("P-X", "Nie", null)))
                    .andExpect(status().isForbidden());
            mvc.perform(as(put("/api/v1/inventory/products/{id}", id), role).content(body("P-1", "Nie", null)))
                    .andExpect(status().isForbidden());
            mvc.perform(as(post("/api/v1/inventory/products/{id}/archive", id), role)).andExpect(status().isForbidden());
            mvc.perform(as(post("/api/v1/inventory/products/{id}/restore", id), role)).andExpect(status().isForbidden());
        }
        mvc.perform(as(get("/api/v1/inventory/products"), "PURCHASER")).andExpect(status().isForbidden());
    }

    @Test
    void operatorCreatesAndReadsButDoesNotUpdateArchiveRestoreOrEditUnits() throws Exception {
        UUID id = create("P-2");
        mvc.perform(as(post("/api/v1/inventory/products"), "WAREHOUSE_OPERATOR").content(body("P-3", "Z dialogu PZ", null)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.sku").value("P-3"))
                .andExpect(jsonPath("$.unitCost").doesNotExist());
        mvc.perform(as(get("/api/v1/inventory/products/{id}", id), "WAREHOUSE_OPERATOR")).andExpect(status().isOk());
        mvc.perform(as(put("/api/v1/inventory/products/{id}", id), "WAREHOUSE_OPERATOR").content(body("P-2", "Nie", null)))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/v1/inventory/products/{id}/archive", id), "WAREHOUSE_OPERATOR"))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/v1/inventory/products/{id}/restore", id), "WAREHOUSE_OPERATOR"))
                .andExpect(status().isForbidden());
        mvc.perform(as(put("/api/v1/inventory/products/{id}/units", id), "WAREHOUSE_OPERATOR").content("[]"))
                .andExpect(status().isForbidden());
    }
}
