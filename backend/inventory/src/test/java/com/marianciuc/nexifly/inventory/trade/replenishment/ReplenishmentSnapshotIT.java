package com.marianciuc.nexifly.inventory.trade.replenishment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.support.StatementCounter;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The internal replenishment snapshot: blocks, ageing boundaries, on-order rules, isolation and statement count. */
class ReplenishmentSnapshotIT extends IntegrationTestBase {

    static final Instant NOW = Instant.parse("2026-06-15T10:00:00Z");
    static final LocalDate TODAY = LocalDate.ofInstant(NOW, NexlifyTime.ZONE);

    @TestConfiguration
    static class CounterConfig {
        @Bean
        static StatementCounter statementCounter() {
            return new StatementCounter();
        }

        /** The service and the test agree on "today" (no DB now()). */
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper json;
    @Autowired
    StatementCounter statements;

    UUID company;
    UUID wh1;
    UUID wh2;

    @BeforeEach
    void fresh() {
        company = UUID.randomUUID();
        wh1 = warehouse(company);
        wh2 = warehouse(company);
    }

    UUID warehouse(UUID owner) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?, ?, ?, 'Magazyn')", id, owner,
                "W" + id.toString().substring(0, 6).toUpperCase());
        return id;
    }

    UUID product(UUID owner, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO products (id, company_id, sku, name, group_name, status) VALUES (?, ?, ?, ?, 'Grupa', ?)""",
                id, owner, "S" + id.toString().substring(0, 8), "Produkt " + id.toString().substring(0, 4), status);
        return id;
    }

    UUID product() {
        return product(company, "ACTIVE");
    }

    void batch(UUID owner, UUID product, UUID warehouse, int onHand, int reserved, int blocked, String cost,
               String receivedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received,
                                     on_hand, reserved, blocked, unit_cost)
                VALUES (?, ?, ?, ?, ?, ?::timestamptz, ?, ?, ?, ?, ?::numeric)""", id, owner, product, warehouse,
                "B" + id.toString().substring(0, 8), receivedAt, onHand, onHand, reserved, blocked, cost);
    }

    /** A batch received {@code days} Warsaw calendar days before the fixed today, at the given Warsaw time. */
    void batchDaysAgo(UUID product, UUID warehouse, int onHand, String cost, int days, LocalTime at) {
        Instant received = TODAY.minusDays(days).atTime(at).atZone(NexlifyTime.ZONE).toInstant();
        batch(company, product, warehouse, onHand, 0, 0, cost, received.toString());
    }

    void batchDaysAgo(UUID product, UUID warehouse, int onHand, String cost, int days) {
        batchDaysAgo(product, warehouse, onHand, cost, days, LocalTime.NOON);
    }

    UUID supplier(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO counterparties (id, company_id, name, is_customer, is_supplier) VALUES (?, ?, ?, false, true)""",
                id, company, name);
        return id;
    }

    UUID purchaseOrder(UUID supplier, UUID warehouse, String status, UUID product, int qty, int received) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO purchase_orders (id, company_id, number, status, counterparty_id, cp_name, warehouse_id,
                                             order_date) VALUES (?, ?, ?, ?, ?, 'Dostawca', ?, current_date)""", id,
                company, "ZZ/" + id.toString().substring(0, 8), status, supplier, warehouse);
        jdbc.update("""
                INSERT INTO purchase_order_lines (id, order_id, line_no, product_id, unit_code, quantity, base_quantity,
                                                  vat_rate, received_base) VALUES (?, ?, 1, ?, 'szt', ?, ?, '23', ?)""",
                UUID.randomUUID(), id, product, qty, qty, received);
        return id;
    }

    JsonNode snapshot(UUID forCompany) throws Exception {
        MvcResult res = mvc.perform(get("/api/v1/internal/inventory/companies/{id}/replenishment-snapshot", forCompany)
                        .header("Authorization", TestJwts.system()).accept("application/json"))
                .andExpect(status().isOk()).andReturn();
        return json.readTree(res.getResponse().getContentAsString());
    }

    JsonNode find(JsonNode snapshot, UUID product) {
        for (JsonNode p : snapshot.get("products")) {
            if (p.get("productId").asString().equals(product.toString())) {
                return p;
            }
        }
        return null;
    }

    @Test
    void systemCallerGetsAllBlocks() throws Exception {
        UUID p = product();
        UUID s = supplier("Hurt Sp. z o.o.");
        batch(company, p, wh1, 60, 10, 5, "2.0000", "2026-01-10T10:00:00Z");
        batch(company, p, wh2, 40, 0, 0, "3.0000", "2026-02-10T10:00:00Z");
        jdbc.update("INSERT INTO stock_levels (id, offer_id, warehouse_id, reorder_point, max_level, reorder_qty) "
                + "VALUES (?, ?, ?, 20, 200, 50)", UUID.randomUUID(), p, wh1);
        UUID po = purchaseOrder(s, wh1, "SENT", p, 30, 0);
        UUID doc = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO stock_documents (id, owner_company_id, type, number, status, warehouse_id, doc_date,
                                             created_by, created_at, posted_at, purchase_order_id)
                VALUES (?, ?, 'PZ', ?, 'POSTED', ?, current_date, 'u', now(), now(), ?)""", doc, company,
                "PZ/" + doc.toString().substring(0, 6), wh1, po);
        jdbc.update("INSERT INTO stock_document_lines (id, document_id, line_no, line_key, offer_id, quantity) "
                + "VALUES (?, ?, 1, 'l1', ?, 5)", UUID.randomUUID(), doc, p);
        UUID movBatch = jdbc.queryForObject("SELECT id FROM batches WHERE offer_id = ? AND warehouse_id = ?",
                UUID.class, p, wh1);
        jdbc.update("""
                INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, quantity, balance_after)
                VALUES (?, ?, '2026-03-01T10:00:00Z', 'WZ/1', 'WZ', -4, 56), (?, ?, '2026-04-01T10:00:00Z', 'MM/1', 'MM', -1, 55)""",
                UUID.randomUUID(), movBatch, UUID.randomUUID(), movBatch);

        JsonNode snap = snapshot(company);
        assertThat(snap.get("asOf").isString()).isTrue();
        JsonNode n = find(snap, p);
        assertThat(n).isNotNull();
        assertThat(n.propertyNames()).containsExactlyInAnyOrder("productId", "sku", "name", "baseUnit", "groupName",
                "status", "onHand", "reserved", "blocked", "available", "onOrder", "valueNet", "avgUnitCost", "ageing",
                "lastReceiptAt", "lastIssueAt", "levels", "lastSupplier");
        assertThat(n.get("onHand").asInt()).isEqualTo(100);
        assertThat(n.get("reserved").asInt()).isEqualTo(10);
        assertThat(n.get("blocked").asInt()).isEqualTo(5);
        assertThat(n.get("available").asInt()).isEqualTo(85);
        assertThat(n.get("onOrder").asInt()).isEqualTo(30);
        assertThat(new BigDecimal(n.get("valueNet").asString())).isEqualByComparingTo("240.00"); // 60*2 + 40*3
        assertThat(new BigDecimal(n.get("avgUnitCost").asString())).isEqualByComparingTo("2.4000");
        assertThat(Instant.parse(n.get("lastReceiptAt").asString())).isEqualTo(Instant.parse("2026-02-10T10:00:00Z"));
        assertThat(Instant.parse(n.get("lastIssueAt").asString())).isEqualTo(Instant.parse("2026-03-01T10:00:00Z"));
        assertThat(n.get("levels")).hasSize(1);
        JsonNode level = n.get("levels").get(0);
        assertThat(level.get("warehouseId").asString()).isEqualTo(wh1.toString());
        assertThat(level.get("reorderPoint").asInt()).isEqualTo(20);
        assertThat(level.get("maxLevel").asInt()).isEqualTo(200);
        assertThat(level.get("reorderQty").asInt()).isEqualTo(50);
        assertThat(n.get("lastSupplier").get("id").asString()).isEqualTo(s.toString());
        assertThat(n.get("lastSupplier").get("name").asString()).isEqualTo("Dostawca");
        assertThat(n.get("ageing")).hasSize(5);
        assertThat(n.get("status").asString()).isEqualTo("ACTIVE");
    }

    @Test
    void productWithoutStockHasNullsAndFiveZeroBuckets() throws Exception {
        UUID p = product();
        JsonNode n = find(snapshot(company), p);
        assertThat(n.get("onHand").asInt()).isZero();
        assertThat(n.get("avgUnitCost").isNull()).isTrue();
        assertThat(n.get("lastReceiptAt").isNull()).isTrue();
        assertThat(n.get("lastIssueAt").isNull()).isTrue();
        assertThat(n.get("lastSupplier").isNull()).isTrue();
        assertThat(n.get("levels")).isEmpty();
        assertThat(n.get("ageing")).hasSize(5);
        assertThat(new BigDecimal(n.get("valueNet").asString())).isEqualByComparingTo("0.00");
    }

    private int qty(JsonNode product, String bucket) {
        for (JsonNode b : product.get("ageing")) {
            if (b.get("bucket").asString().equals(bucket)) {
                return b.get("qty").asInt();
            }
        }
        throw new AssertionError("no bucket " + bucket);
    }

    @Test
    void ageingBoundaries() throws Exception {
        UUID p = product();
        batchDaysAgo(p, wh1, 1, "10.0000", 30);
        batchDaysAgo(p, wh1, 2, "10.0000", 31);
        batchDaysAgo(p, wh1, 4, "10.0000", 90);
        batchDaysAgo(p, wh1, 8, "10.0000", 91);
        batchDaysAgo(p, wh1, 16, "10.0000", 180);
        batchDaysAgo(p, wh1, 32, "10.0000", 181);
        batchDaysAgo(p, wh1, 64, "10.0000", 365);
        batchDaysAgo(p, wh1, 128, "10.0000", 366);
        JsonNode n = find(snapshot(company), p);
        List<String> order = new java.util.ArrayList<>();
        n.get("ageing").forEach(b -> order.add(b.get("bucket").asString()));
        assertThat(order).containsExactly("D0_30", "D31_90", "D91_180", "D181_365", "D365_PLUS");
        assertThat(qty(n, "D0_30")).isEqualTo(1);
        assertThat(qty(n, "D31_90")).isEqualTo(2 + 4);
        assertThat(qty(n, "D91_180")).isEqualTo(8 + 16);
        assertThat(qty(n, "D181_365")).isEqualTo(32 + 64);
        assertThat(qty(n, "D365_PLUS")).isEqualTo(128);
        assertThat(new BigDecimal(n.get("ageing").get(4).get("valueNet").asString())).isEqualByComparingTo("1280.00");
    }

    @Test
    void ageingUsesWarsawDate() throws Exception {
        UUID p = product();
        // 00:30 Warsaw is the evening before in UTC; the Warsaw date still gives age 31
        batchDaysAgo(p, wh1, 3, "1.0000", 31, LocalTime.of(0, 30));
        JsonNode n = find(snapshot(company), p);
        assertThat(qty(n, "D31_90")).isEqualTo(3);
        assertThat(qty(n, "D0_30")).isZero();
    }

    @Test
    void onOrderOfPartiallyReceivedOrder() throws Exception {
        UUID p = product();
        UUID s = supplier("S");
        purchaseOrder(s, wh1, "PARTIALLY_RECEIVED", p, 100, 40);
        assertThat(find(snapshot(company), p).get("onOrder").asInt()).isEqualTo(60);
        purchaseOrder(s, wh1, "CANCELLED", p, 500, 0);
        purchaseOrder(s, wh1, "DRAFT", p, 500, 0);
        purchaseOrder(s, wh1, "RECEIVED", p, 500, 500);
        assertThat(find(snapshot(company), p).get("onOrder").asInt()).isEqualTo(60);
        UUID q = product();
        purchaseOrder(s, wh1, "CANCELLED", q, 70, 0);
        purchaseOrder(s, wh1, "DRAFT", q, 70, 0);
        assertThat(find(snapshot(company), q).get("onOrder").asInt()).isZero();
        purchaseOrder(s, wh1, "SENT", q, 10, 12); // over-received never goes negative
        assertThat(find(snapshot(company), q).get("onOrder").asInt()).isZero();
    }

    @Test
    void archivedOnlyWithStock() throws Exception {
        UUID withStock = product(company, "ARCHIVED");
        UUID without = product(company, "ARCHIVED");
        batch(company, withStock, wh1, 5, 0, 0, "1.0000", "2026-01-01T10:00:00Z");
        JsonNode snap = snapshot(company);
        assertThat(find(snap, withStock)).isNotNull();
        assertThat(find(snap, withStock).get("status").asString()).isEqualTo("ARCHIVED");
        assertThat(find(snap, without)).isNull();
    }

    @Test
    void otherCompaniesProductsAbsent() throws Exception {
        UUID mine = product();
        UUID other = UUID.randomUUID();
        UUID otherWh = warehouse(other);
        UUID theirs = product(other, "ACTIVE");
        batch(other, theirs, otherWh, 9, 0, 0, "1.0000", "2026-01-01T10:00:00Z");
        JsonNode snap = snapshot(company);
        assertThat(find(snap, mine)).isNotNull();
        assertThat(find(snap, theirs)).isNull();
        assertThat(find(snapshot(other), theirs).get("onHand").asInt()).isEqualTo(9);
        assertThat(find(snapshot(other), mine)).isNull();
    }

    @Test
    void otherCompaniesOrdersDocumentsAndIssuesDoNotLeak() throws Exception {
        UUID mine = product();
        UUID other = UUID.randomUUID();
        UUID otherWh = warehouse(other);
        UUID theirSupplier = UUID.randomUUID();
        jdbc.update("INSERT INTO counterparties (id, company_id, name, is_customer, is_supplier) VALUES (?, ?, 'Obcy', false, true)",
                theirSupplier, other);
        // company B's order, PZ and WZ all point at company A's product id
        UUID po = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO purchase_orders (id, company_id, number, status, counterparty_id, cp_name, warehouse_id, order_date)
                VALUES (?, ?, 'ZZ/X', 'SENT', ?, 'Obcy', ?, current_date)""", po, other, theirSupplier, otherWh);
        jdbc.update("""
                INSERT INTO purchase_order_lines (id, order_id, line_no, product_id, unit_code, quantity, base_quantity, vat_rate)
                VALUES (?, ?, 1, ?, 'szt', 50, 50, '23')""", UUID.randomUUID(), po, mine);
        UUID doc = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO stock_documents (id, owner_company_id, type, number, status, warehouse_id, doc_date, created_by,
                                             created_at, posted_at, purchase_order_id)
                VALUES (?, ?, 'PZ', 'PZ/OTHER', 'POSTED', ?, current_date, 'u', now(), now(), ?)""", doc, other, otherWh, po);
        jdbc.update("INSERT INTO stock_document_lines (id, document_id, line_no, line_key, offer_id, quantity) VALUES (?, ?, 1, 'l1', ?, 5)",
                UUID.randomUUID(), doc, mine);
        UUID theirBatch = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received, on_hand, unit_cost)
                VALUES (?, ?, ?, ?, 'BO', now(), 5, 5, 1)""", theirBatch, other, mine, otherWh);
        jdbc.update("INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, quantity, balance_after) "
                + "VALUES (?, ?, now(), 'WZ/O', 'WZ', -1, 4)", UUID.randomUUID(), theirBatch);
        JsonNode n = find(snapshot(company), mine);
        assertThat(n.get("onOrder").asInt()).isZero();
        assertThat(n.get("lastSupplier").isNull()).isTrue();
        assertThat(n.get("lastIssueAt").isNull()).isTrue();
        assertThat(n.get("onHand").asInt()).isZero();
    }

    @Test
    void reversedWzDoesNotCountAsLastIssue() throws Exception {
        UUID p = product();
        batch(company, p, wh1, 50, 0, 0, "1.0000", "2026-01-10T10:00:00Z");
        UUID b = jdbc.queryForObject("SELECT id FROM batches WHERE offer_id = ?", UUID.class, p);
        UUID liveDoc = wzDocument("WZ/LIVE", "POSTED");
        UUID stornoDoc = wzDocument("WZ/STORNO", "CANCELLED");
        jdbc.update("""
                INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, quantity, balance_after) VALUES
                (?, ?, '2026-03-01T10:00:00Z', 'WZ/LIVE', 'WZ', -4, 46),
                (?, ?, '2026-05-01T10:00:00Z', 'WZ/STORNO', 'WZ', -6, 40),
                (?, ?, '2026-05-02T10:00:00Z', 'WZ/STORNO', 'WZ', 6, 46)""",
                UUID.randomUUID(), b, UUID.randomUUID(), b, UUID.randomUUID(), b);
        assertThat(liveDoc).isNotNull();
        assertThat(stornoDoc).isNotNull();
        assertThat(Instant.parse(find(snapshot(company), p).get("lastIssueAt").asString()))
                .isEqualTo(Instant.parse("2026-03-01T10:00:00Z"));
        UUID q = product();
        batch(company, q, wh1, 5, 0, 0, "1.0000", "2026-01-10T10:00:00Z");
        UUID bq = jdbc.queryForObject("SELECT id FROM batches WHERE offer_id = ?", UUID.class, q);
        UUID only = wzDocument("WZ/ONLY", "CANCELLED");
        assertThat(only).isNotNull();
        jdbc.update("INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, quantity, balance_after) "
                + "VALUES (?, ?, '2026-05-01T10:00:00Z', 'WZ/ONLY', 'WZ', -2, 3)", UUID.randomUUID(), bq);
        assertThat(find(snapshot(company), q).get("lastIssueAt").isNull()).isTrue();
    }

    UUID wzDocument(String number, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO stock_documents (id, owner_company_id, type, number, status, warehouse_id, doc_date, created_by,
                                             created_at, posted_at)
                VALUES (?, ?, 'WZ', ?, ?, ?, current_date, 'u', now(), now())""", id, company, number, status, wh1);
        return id;
    }

    @Test
    void productIdFilterReturnsOnlyThatProductsBlocks() throws Exception {
        UUID p = product();
        UUID q = product();
        UUID s = supplier("Hurt");
        batch(company, p, wh1, 60, 0, 0, "2.0000", "2026-01-10T10:00:00Z");
        batch(company, q, wh1, 7, 0, 0, "1.0000", "2026-01-10T10:00:00Z");
        jdbc.update("INSERT INTO stock_levels (id, offer_id, warehouse_id, reorder_point) VALUES (?, ?, ?, 20)",
                UUID.randomUUID(), p, wh1);
        jdbc.update("INSERT INTO stock_levels (id, offer_id, warehouse_id, reorder_point) VALUES (?, ?, ?, 3)",
                UUID.randomUUID(), q, wh1);
        purchaseOrder(s, wh1, "SENT", p, 30, 0);
        purchaseOrder(s, wh1, "SENT", q, 11, 0);

        MvcResult res = mvc.perform(get("/api/v1/internal/inventory/companies/{id}/replenishment-snapshot", company)
                        .param("productId", p.toString()).header("Authorization", TestJwts.system())
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn();
        JsonNode snap = json.readTree(res.getResponse().getContentAsString());
        assertThat(snap.get("products")).hasSize(1);
        JsonNode n = snap.get("products").get(0);
        assertThat(n.get("productId").asString()).isEqualTo(p.toString());
        assertThat(n.get("onHand").asInt()).isEqualTo(60);
        assertThat(n.get("onOrder").asInt()).isEqualTo(30);
        assertThat(n.get("levels")).hasSize(1);
        assertThat(n.get("levels").get(0).get("reorderPoint").asInt()).isEqualTo(20);

        // another company's product id yields nothing
        UUID other = UUID.randomUUID();
        MvcResult none = mvc.perform(get("/api/v1/internal/inventory/companies/{id}/replenishment-snapshot", other)
                        .param("productId", p.toString()).header("Authorization", TestJwts.system())
                        .accept("application/json"))
                .andExpect(status().isOk()).andReturn();
        assertThat(json.readTree(none.getResponse().getContentAsString()).get("products")).isEmpty();
    }

    @Test
    void userTokenIs403() throws Exception {
        mvc.perform(as(get("/api/v1/internal/inventory/companies/{id}/replenishment-snapshot", company), company,
                "COMPANY_ADMIN", "SELL")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/internal/inventory/companies/{id}/replenishment-snapshot", company))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void statementCountIndependentOfProducts() throws Exception {
        UUID one = UUID.randomUUID();
        UUID wOne = warehouse(one);
        UUID p1 = product(one, "ACTIVE");
        batch(one, p1, wOne, 5, 0, 0, "1.0000", "2026-01-01T10:00:00Z");
        UUID many = UUID.randomUUID();
        UUID wMany = warehouse(many);
        for (int i = 0; i < 30; i++) {
            UUID p = product(many, "ACTIVE");
            batch(many, p, wMany, 5 + i, 0, 0, "1.0000", "2026-01-01T10:00:00Z");
            jdbc.update("INSERT INTO stock_levels (id, offer_id, warehouse_id, reorder_point) VALUES (?, ?, ?, 3)",
                    UUID.randomUUID(), p, wMany);
        }
        int a = statements.count(() -> call(one));
        int b = statements.count(() -> call(many));
        assertThat(a).as("seven blocks, one statement each").isEqualTo(7);
        assertThat(b).isEqualTo(a);
    }

    private void call(UUID c) {
        try {
            snapshot(c);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
