package com.marianciuc.nexifly.inventory.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.ObjectMapper;

/** Product CRUD on the real schema: every test works in its own company (no offers, no seller profile). */
class ProductApiIT extends IntegrationTestBase {

    static final String ROLES = "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR";
    static final UUID SEEDED_STOCKED_OFFER = UUID.fromString("30000000-0000-0000-0000-000000000001");
    static final UUID MASTER = UUID.fromString("20000000-0000-0000-0000-000000000001");
    static final String GTIN = "5901234123457";

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper json;
    @Autowired
    ProductService products;
    @Autowired
    PlatformTransactionManager tx;

    UUID company;
    ExecutorService pool;

    @BeforeEach
    void freshCompany() {
        company = UUID.randomUUID();
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder b) {
        return as(b, company, ROLES, "SELL");
    }

    String body(String sku, String name, String gtin) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\""
                + (gtin == null ? "" : ",\"gtin\":\"" + gtin + "\"") + "}";
    }

    MvcResult create(String sku, String name, String gtin) throws Exception {
        return mvc.perform(admin(post("/api/v1/inventory/products")).content(body(sku, name, gtin))).andReturn();
    }

    UUID createOk(String sku, String name, String gtin) throws Exception {
        MvcResult r = create(sku, name, gtin);
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return UUID.fromString(json.readTree(r.getResponse().getContentAsString()).get("id").asString());
    }

    long upserts(UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'ProductUpserted'",
                Long.class, id);
    }

    @Test
    void createsWithoutGtinAndCategory() throws Exception {
        mvc.perform(admin(post("/api/v1/inventory/products")).content(body("A-1", "Taśma", null)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.baseUnit").value("szt"))
                .andExpect(jsonPath("$.baseUnitLabel").value("szt."))
                .andExpect(jsonPath("$.vatRate").value("23"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.published").value(false))
                .andExpect(jsonPath("$.gtin").doesNotExist());
        UUID id = jdbc.queryForObject("SELECT id FROM products WHERE company_id = ?", UUID.class, company);
        assertThat(upserts(id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT tenant_id FROM outbox_events WHERE aggregate_id = ?", UUID.class, id))
                .isEqualTo(company);
        assertThat(jdbc.queryForObject("SELECT payload->'payload'->>'productId' FROM outbox_events WHERE aggregate_id = ?",
                String.class, id)).isEqualTo(id.toString());
    }

    @Test
    void rejectsDuplicateSku() throws Exception {
        createOk("DUP-1", "Pierwszy", null);
        mvc.perform(admin(post("/api/v1/inventory/products")).content(body("DUP-1", "Drugi", null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_SKU_EXISTS"));
    }

    @Test
    void rejectsBadGtin() throws Exception {
        mvc.perform(admin(post("/api/v1/inventory/products")).content(body("G-1", "Zły kod", "5901234123458")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("GTIN_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("gtin"));
    }

    @Test
    void rejectsMissingNameAndUnknownUnit() throws Exception {
        mvc.perform(admin(post("/api/v1/inventory/products")).content("{\"sku\":\"X-1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(admin(post("/api/v1/inventory/products"))
                        .content("{\"sku\":\"X-2\",\"name\":\"N\",\"baseUnit\":\"worek\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(admin(post("/api/v1/inventory/products"))
                        .content("{\"sku\":\"X-3\",\"name\":\"N\",\"vatRate\":\"17\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(admin(post("/api/v1/inventory/products"))
                        .content("{\"sku\":\"X-4\",\"name\":\"N\",\"categoryId\":\"no-such-category\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CATALOG_CATEGORY_UNKNOWN"));
    }

    @Test
    void rejectsGtinOfAnotherActiveProduct() throws Exception {
        UUID first = createOk("G-A", "Pierwszy", GTIN);
        mvc.perform(admin(post("/api/v1/inventory/products")).content(body("G-B", "Drugi", GTIN)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_GTIN_EXISTS"));
        mvc.perform(admin(post("/api/v1/inventory/products/{id}/archive", first))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED"));
        createOk("G-B", "Drugi", GTIN);
    }

    @Test
    void searchFindsByNameSkuGtin() throws Exception {
        createOk("SRCH-100", "Tasma Pakowa", GTIN);
        createOk("OTHER-1", "Folia", null);
        for (String q : List.of("tasma", "TASMA PAK", "srch-1", "5901234", "100")) {
            mvc.perform(admin(get("/api/v1/inventory/products")).param("q", q))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].sku").value("SRCH-100"));
        }
        mvc.perform(admin(get("/api/v1/inventory/products")))
                .andExpect(jsonPath("$.totalElements").value(2));
        mvc.perform(admin(get("/api/v1/inventory/products")).param("q", "%"))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(admin(get("/api/v1/inventory/products")).param("status", "ARCHIVED"))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(admin(get("/api/v1/inventory/products")).param("status", "DELETED"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void foreignProductIs404() throws Exception {
        UUID id = createOk("MINE-1", "Moje", null);
        UUID other = UUID.randomUUID();
        for (MockHttpServletRequestBuilder req : List.of(
                get("/api/v1/inventory/products/{id}", id),
                put("/api/v1/inventory/products/{id}", id).content(body("MINE-1", "Moje", null)),
                post("/api/v1/inventory/products/{id}/archive", id))) {
            mvc.perform(as(req, other, ROLES, "SELL"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        }
        mvc.perform(admin(get("/api/v1/inventory/products/{id}", "not-a-uuid")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    void archiveWithStockIs409() throws Exception {
        UUID agro = AGRO;
        assertThat(jdbc.queryForObject("SELECT sum(on_hand) FROM batches WHERE offer_id = ?", Long.class,
                SEEDED_STOCKED_OFFER)).isPositive();
        mvc.perform(as(post("/api/v1/inventory/products/{id}/archive", SEEDED_STOCKED_OFFER), agro, ROLES, "SELL"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_HAS_STOCK"));
        assertThat(jdbc.queryForObject("SELECT status FROM products WHERE id = ?", String.class, SEEDED_STOCKED_OFFER))
                .isEqualTo("ACTIVE");
    }

    @Test
    void archiveRacesWithReceipt() throws Exception {
        UUID warehouse = warehouse();
        // 1) a receipt holds the product lock: archive must wait for it and then see its stock
        UUID held = createOk("RACE-HELD", "Przyjęcie trzyma blokadę", null);
        CountDownLatch locked = new CountDownLatch(1);
        Future<?> receipt = pool.submit(() -> new TransactionTemplate(tx).executeWithoutResult(s -> {
            lockShare(held);
            locked.countDown();
            sleep(400);
            insertBatch(held, warehouse, "H1");
        }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
        mvc.perform(admin(post("/api/v1/inventory/products/{id}/archive", held)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_HAS_STOCK"));
        receipt.get(10, TimeUnit.SECONDS);
        assertThat(statusOf(held)).isEqualTo("ACTIVE");

        // 2) free-running races: whoever wins, an ARCHIVED product never has stock on hand
        List<UUID> raced = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            UUID id = createOk("RACE-" + i, "Wyścig " + i, null);
            raced.add(id);
            CyclicBarrier start = new CyclicBarrier(2);
            String batchNo = "R" + i;
            Future<?> r = pool.submit(() -> {
                await(start);
                new TransactionTemplate(tx).executeWithoutResult(s -> {
                    lockShare(id);
                    if ("ACTIVE".equals(statusOf(id))) {
                        insertBatch(id, warehouse, batchNo);
                    }
                });
            });
            Future<Integer> a = pool.submit(() -> {
                await(start);
                return mvc.perform(admin(post("/api/v1/inventory/products/{id}/archive", id)))
                        .andReturn().getResponse().getStatus();
            });
            r.get(10, TimeUnit.SECONDS);
            assertThat(a.get(10, TimeUnit.SECONDS)).isIn(200, 409);
        }
        for (UUID id : raced) {
            Long onHand = jdbc.queryForObject("SELECT COALESCE(sum(on_hand), 0) FROM batches WHERE offer_id = ?", Long.class, id);
            assertThat(statusOf(id).equals("ARCHIVED") && onHand > 0).as("product %s: %s with %s on hand", id, statusOf(id), onHand).isFalse();
        }
    }

    @Test
    void operatorCanReadAndCreateButNotUpdate() throws Exception {
        UUID id = createOk("OP-1", "Operator czyta", null);
        mvc.perform(as(get("/api/v1/inventory/products"), company, "WAREHOUSE_OPERATOR", "SELL"))
                .andExpect(status().isOk());
        mvc.perform(as(get("/api/v1/inventory/products/{id}", id), company, "WAREHOUSE_OPERATOR", "SELL"))
                .andExpect(status().isOk());
        mvc.perform(as(post("/api/v1/inventory/products"), company, "WAREHOUSE_OPERATOR", "SELL")
                        .content(body("OP-2", "Z dialogu PZ", null)))
                .andExpect(status().isCreated());
        mvc.perform(as(put("/api/v1/inventory/products/{id}", id), company, "WAREHOUSE_OPERATOR", "SELL")
                        .content(body("OP-1", "Nie wolno", null)))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/inventory/products"), company, "PURCHASER", "BUY"))
                .andExpect(status().isForbidden());
    }

    @Test
    void updateMirrorsOfferColumns() throws Exception {
        UUID offer = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, unit, net_price, unit_cost)
                VALUES (?, ?, ?, 'MIR-1', 'ACTIVE', 'szt.', 20.00, 0)""", offer, MASTER, company);
        // the BEFORE INSERT trigger created the product with the offer's id
        mvc.perform(admin(get("/api/v1/inventory/products/{id}", offer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.published").value(true))
                .andExpect(jsonPath("$.offerStatus").value("ACTIVE"));
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", offer))
                        .content("{\"sku\":\"MIR-2\",\"name\":\"Zmieniony\",\"baseUnit\":\"kg\",\"weightKg\":4.5,"
                                + "\"grossWeightKg\":5.25,\"dimensionsMm\":\"100x200x300\",\"batchPolicy\":\"FIFO\","
                                + "\"minShelfDays\":14}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weightKg").value(4.5));
        var row = jdbc.queryForMap("SELECT sku, unit, weight_kg, gross_weight_kg, dimensions_mm, batch_policy, min_shelf_days, net_price "
                + "FROM offers WHERE id = ?", offer);
        assertThat(row).containsEntry("sku", "MIR-2").containsEntry("unit", "kg")
                .containsEntry("dimensions_mm", "100x200x300").containsEntry("batch_policy", "FIFO")
                .containsEntry("min_shelf_days", 14);
        assertThat(((java.math.BigDecimal) row.get("weight_kg")).doubleValue()).isEqualTo(4.5);
        assertThat(((java.math.BigDecimal) row.get("gross_weight_kg")).doubleValue()).isEqualTo(5.25);
        assertThat(((java.math.BigDecimal) row.get("net_price")).doubleValue()).isEqualTo(20.0);
        assertThat(upserts(offer)).isEqualTo(1);
    }

    @Test
    void updateKeepsOwnSkuAndGtinWithoutConflict() throws Exception {
        UUID id = createOk("SELF-1", "Sam", GTIN);
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", id)).content(body("SELF-1", "Sam, nowa nazwa", GTIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Sam, nowa nazwa"));
        UUID other = createOk("SELF-2", "Drugi", null);
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", other)).content(body("SELF-1", "Drugi", null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_SKU_EXISTS"));
    }

    @Test
    void unchangedInvalidGtinIsNotRevalidatedOnUpdate() throws Exception {
        String bad = "5901234890011";
        UUID id = createOk("OLD-1", "Stary", null);
        jdbc.update("UPDATE products SET gtin = ? WHERE id = ?", bad, id);
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", id)).content(body("OLD-1", "Nowa nazwa", bad)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Nowa nazwa"))
                .andExpect(jsonPath("$.gtin").value(bad));
        mvc.perform(admin(put("/api/v1/inventory/products/{id}", id))
                        .content(body("OLD-1", "Nowa nazwa", "5901234890012")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("GTIN_INVALID"));
        assertThat(jdbc.queryForObject("SELECT gtin FROM products WHERE id = ?", String.class, id)).isEqualTo(bad);
    }

    @Test
    void ensureForOfferRejectsBlankSkuAndName() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> products.ensureForOffer(company, UUID.randomUUID(), " ", "Nazwa", null, "szt."))
                .hasMessageContaining("sku");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> products.ensureForOffer(company, UUID.randomUUID(), "E-1", null, null, "szt."))
                .hasMessageContaining("name");
        UUID id = UUID.randomUUID();
        assertThat(products.ensureForOffer(company, id, "E-2", "Z oferty", null, "opak.").getBaseUnit()).isEqualTo("opak");
        assertThat(products.ensureForOffer(company, id, "ignored", "ignored", null, "kg").getSku()).isEqualTo("E-2");
    }

    // ------------------------------------------------------------------------------------------ helpers

    UUID warehouse() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?, ?, ?, 'Magazyn')",
                id, company, "W" + id.toString().substring(0, 5).toUpperCase());
        return id;
    }

    /** What a receipt does before it creates a batch (Task 3): the product row {@code FOR SHARE}. */
    void lockShare(UUID product) {
        jdbc.queryForList("SELECT id FROM products WHERE id = ? FOR SHARE", product);
    }

    String statusOf(UUID product) {
        return jdbc.queryForObject("SELECT status FROM products WHERE id = ?", String.class, product);
    }

    void insertBatch(UUID product, UUID warehouse, String batchNo) {
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received, on_hand)
                VALUES (?, ?, ?, ?, ?, now(), 5, 5)""", UUID.randomUUID(), company, product, warehouse, batchNo);
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
