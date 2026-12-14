package com.marianciuc.nexifly.inventory.mixup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.location.LocationItBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Nightly movement-anomaly rules: they only insert hints and pair memory, never post anything. */
class MovementAnomalyRulesIT extends LocationItBase {

    @Autowired
    MovementAnomalyRules rules;

    UUID x;
    UUID y;
    LocalDate today;

    @BeforeEach
    void stock() throws Exception {
        newCompany(true);
        today = LocalDate.now(NexlifyTime.ZONE);
        x = product("MA-1");
        y = product("MA-2");
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm brąz', group_name = 'Taśmy', unit_cost = 2.00 WHERE id = ?", x);
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm przezr.', group_name = 'Taśmy', unit_cost = 2.10 WHERE id = ?", y);
    }

    // ---------------------------------------------------------------- helpers

    /** The stock has lain there for a month: its receipts are outside every look-back window. */
    @Override
    protected UUID receive(String warehouseCode, UUID product, String batchNo, int qty, String location)
            throws Exception {
        UUID batch = super.receive(warehouseCode, product, batchNo, qty, location);
        jdbc.update("UPDATE stock_documents SET doc_date = ? WHERE owner_company_id = ? AND type = 'PZ'",
                java.sql.Date.valueOf(today.minusDays(30)), company);
        return batch;
    }

    int run() {
        return rules.run(company, today);
    }

    List<Map<String, Object>> hints(String source) {
        return jdbc.queryForList("SELECT * FROM mixup_hints WHERE company_id = ? AND source = ? ORDER BY created_at",
                company, source);
    }

    int hintCount() {
        return jdbc.queryForObject("SELECT count(*) FROM mixup_hints WHERE company_id = ?", Integer.class, company);
    }

    int memoryCount(String kind) {
        return jdbc.queryForObject("SELECT count(*) FROM mixup_pair_memory WHERE company_id = ? AND kind = ?",
                Integer.class, company, kind);
    }

    void post(String type, UUID product, String batchNo, int qty, org.springframework.test.web.servlet.ResultMatcher expected)
            throws Exception {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("id", "l1");
        line.put("productId", product.toString());
        line.put("productName", "");
        line.put("batchNo", batchNo);
        line.put("quantity", qty);
        line.put("price", "0");
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("type", type);
        doc.put("warehouseCode", whCode);
        doc.put("date", today.toString());
        doc.put("lines", List.of(line));
        doc.put("costs", List.of());
        call(owner(post("/api/v1/inventory/documents")).content(JsonText.write(doc)), expected);
    }

    void refusal(UUID product, int requested, int available, Instant at) {
        refusal(product, requested, available, available, at);
    }

    /** {@code productAvailable}: free quantity of the whole product in the warehouse at the time (null = unknown). */
    void refusal(UUID product, int requested, int available, Integer productAvailable, Instant at) {
        jdbc.update("""
                INSERT INTO issue_refusals (id, company_id, warehouse_id, product_id, document_type, requested, available,
                                            product_available, at)
                VALUES (?, ?, ?, ?, 'WZ', ?, ?, ?, ?)""", UUID.randomUUID(), company, whId, product, requested, available,
                productAvailable, Timestamp.from(at));
    }

    void awaitRefusals(int expected) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (jdbc.queryForObject("SELECT count(*) FROM issue_refusals WHERE company_id = ?", Integer.class, company)
                    >= expected) {
                return;
            }
            Thread.sleep(100);
        }
    }

    /** A batch row without a document: stock that is simply there. */
    UUID stockRow(UUID product, int qty) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received, on_hand,
                                     unit_cost)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 2.00)""", id, company, product, whId, "R" + id.toString().substring(0, 8),
                Timestamp.from(Instant.now().minus(40, ChronoUnit.DAYS)), qty, qty);
        return id;
    }

    UUID similar(String sku, String name) {
        UUID id = product(sku);
        jdbc.update("UPDATE products SET name = ?, group_name = 'Taśmy', unit_cost = 2.05 WHERE id = ?", name, id);
        return id;
    }

    void addLine(UUID document, int lineNo, UUID product, int qty, int allocated) {
        jdbc.update("""
                INSERT INTO stock_document_lines (id, document_id, line_no, line_key, offer_id, quantity, allocated)
                VALUES (?, ?, ?, ?, ?, ?, ?)""", UUID.randomUUID(), document, lineNo, "l" + lineNo, product, qty, allocated);
    }

    UUID document(String type, String number, LocalDate date, String supplier, String refNo, UUID product, int qty) {
        UUID id = UUID.randomUUID();
        Instant at = date.atTime(12, 0).atZone(NexlifyTime.ZONE).toInstant();
        jdbc.update("""
                INSERT INTO stock_documents (id, owner_company_id, type, number, status, warehouse_id, doc_date,
                                             supplier_name, ref_doc_no, created_by, created_at, posted_at)
                VALUES (?, ?, ?, ?, 'POSTED', ?, ?, ?, ?, 'test', ?, ?)""", id, company, type, number, whId,
                java.sql.Date.valueOf(date), supplier, refNo, Timestamp.from(at), Timestamp.from(at));
        if (product != null) {
            jdbc.update("""
                    INSERT INTO stock_document_lines (id, document_id, line_no, line_key, offer_id, quantity)
                    VALUES (?, ?, 1, 'l1', ?, ?)""", UUID.randomUUID(), id, product, qty);
        }
        return id;
    }

    void usage(UUID batch, int daysAgo, int qty) {
        jdbc.update("""
                INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, quantity, balance_after)
                VALUES (?, ?, ?, 'WZ/T', 'WZ', ?, 0)""", UUID.randomUUID(), batch,
                Timestamp.from(Instant.now().minus(daysAgo, ChronoUnit.DAYS)), -qty);
    }

    UUID stocktake(LocalDate postedOn, UUID... counted) {
        UUID id = UUID.randomUUID();
        Instant at = postedOn.atTime(10, 0).atZone(NexlifyTime.ZONE).toInstant();
        jdbc.update("""
                INSERT INTO stocktakes (id, owner_company_id, warehouse_id, number, status, started_at, posted_at)
                VALUES (?, ?, ?, ?, 'POSTED', ?, ?)""", id, company, whId, "INW/T/" + id, Timestamp.from(at),
                Timestamp.from(at));
        int no = 1;
        for (UUID p : counted) { // the scope of the stocktake: lines of the products it counted
            jdbc.update("""
                    INSERT INTO stocktake_lines (id, stocktake_id, line_no, batch_id, product_name, expected, counted,
                                                 product_id, added)
                    VALUES (?, ?, ?, NULL, 'p', 1, 1, ?, TRUE)""", UUID.randomUUID(), id, no++, p);
        }
        return id;
    }

    void stocktakeHint(UUID stocktake, UUID shortage, UUID surplus) {
        jdbc.update("""
                INSERT INTO mixup_hints (id, company_id, warehouse_id, source, stocktake_id, shortage_product_id,
                                         surplus_product_id, shortage_qty, surplus_qty, score, status)
                VALUES (?, ?, ?, 'STOCKTAKE', ?, ?, ?, 4, 5, 0.70, 'ACCEPTED')""", UUID.randomUUID(), company, whId,
                stocktake, shortage, surplus);
    }

    // ---------------------------------------------------------------- ISSUE_REFUSED

    @Test
    void issueRefusedWithIdleSimilarProduct() throws Exception {
        receive(x, "BX", 5, "A-01");
        receive(y, "BY", 10, "A-02");
        post("WZ", x, "BX", 9, status().isUnprocessableEntity());
        awaitRefusals(1);

        assertThat(run()).isEqualTo(1);
        List<Map<String, Object>> found = hints("ISSUE_REFUSED");
        assertThat(found).hasSize(1);
        Map<String, Object> h = found.getFirst();
        assertThat(h.get("status")).isEqualTo("NEW");
        assertThat(h.get("shortage_product_id")).isEqualTo(x);
        assertThat(h.get("surplus_product_id")).isEqualTo(y);
        assertThat(h.get("shortage_qty")).isEqualTo(4);
        assertThat(h.get("surplus_qty")).isEqualTo(10);
        assertThat(h.get("stocktake_id")).isNull();
        assertThat(((BigDecimal) h.get("score")).doubleValue()).isGreaterThanOrEqualTo(0.5);
        assertThat(h.get("decided_by")).isNull();

        // Y moved yesterday: not idle, no hint
        jdbc.update("DELETE FROM mixup_hints WHERE company_id = ?", company);
        post("WZ", y, "BY", 1, status().isOk());
        jdbc.update("UPDATE batch_movements SET at = ? WHERE batch_id = ? AND quantity < 0",
                Timestamp.from(Instant.now().minus(1, ChronoUnit.DAYS)), batchId(y, "BY"));
        assertThat(run()).isZero();
        assertThat(hintCount()).isZero();
    }

    @Test
    void refusalIsRecordedEvenThoughPostingRolledBack() throws Exception {
        receive(x, "BX", 5, "A-01");
        int docsBefore = jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE owner_company_id = ?",
                Integer.class, company);
        mvcPost("WZ", x, "BX", 9);
        awaitRefusals(1);
        Map<String, Object> r = jdbc.queryForMap("SELECT * FROM issue_refusals WHERE company_id = ?", company);
        assertThat(r.get("product_id")).isEqualTo(x);
        assertThat(r.get("warehouse_id")).isEqualTo(whId);
        assertThat(r.get("document_type")).isEqualTo("WZ");
        assertThat(r.get("requested")).isEqualTo(9);
        assertThat(r.get("available")).isEqualTo(5);
        assertThat(r.get("product_available")).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE owner_company_id = ?", Integer.class,
                company)).isEqualTo(docsBefore);
        assertThat(jdbc.queryForObject("SELECT on_hand FROM batches WHERE offer_id = ?", Integer.class, x)).isEqualTo(5);
    }

    @Test
    void refusedRwAndMmAreRecordedLikeAWz() throws Exception {
        receive(x, "BX", 5, "A-01");
        String other = "M" + company.toString().substring(0, 5).toUpperCase();
        warehouse(company, other);
        Map<String, Object> rw = doc("RW", x, "BX", 9);
        rw.put("reason", "DAMAGE");
        mvc.perform(owner(post("/api/v1/inventory/documents")).content(JsonText.write(rw)))
                .andExpect(status().isUnprocessableEntity());
        Map<String, Object> mm = doc("MM", x, "BX", 9);
        mm.put("targetWarehouseCode", other);
        mvc.perform(owner(post("/api/v1/inventory/documents")).content(JsonText.write(mm)))
                .andExpect(status().isUnprocessableEntity());
        awaitRefusals(2);
        assertThat(jdbc.queryForList("SELECT document_type FROM issue_refusals WHERE company_id = ? ORDER BY 1",
                String.class, company)).containsExactly("MM", "RW");
    }

    @Test
    void aFailingRecorderStillGivesTheClientTheOriginalError() throws Exception {
        receive(x, "BX", 5, "A-01");
        jdbc.execute("ALTER TABLE issue_refusals RENAME TO issue_refusals_off");
        try {
            mvcPost("WZ", x, "BX", 9); // 422 DOCUMENT_INVALID although the recorder cannot write
            Thread.sleep(500);
        } finally {
            jdbc.execute("ALTER TABLE issue_refusals_off RENAME TO issue_refusals");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_refusals WHERE company_id = ?", Integer.class, company))
                .isZero();
    }

    private Map<String, Object> doc(String type, UUID product, String batchNo, int qty) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("id", "l1");
        line.put("productId", product.toString());
        line.put("productName", "");
        line.put("batchNo", batchNo);
        line.put("quantity", qty);
        line.put("price", "0");
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("type", type);
        doc.put("warehouseCode", whCode);
        doc.put("date", today.toString());
        doc.put("lines", List.of(line));
        doc.put("costs", List.of());
        return doc;
    }

    private void mvcPost(String type, UUID product, String batchNo, int qty) throws Exception {
        mvc.perform(owner(post("/api/v1/inventory/documents")).content(JsonText.write(doc(type, product, batchNo, qty))))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("DOCUMENT_INVALID"));
    }

    @Test
    void refusalOfTheWrongBatchIsNotAShortage() throws Exception {
        receive(x, "BX", 5, "A-01");
        receive(x, "BX2", 20, "A-01"); // the product has 25, only the named batch was too small
        receive(y, "BY", 10, "A-02");
        mvcPost("WZ", x, "BX", 9);
        awaitRefusals(1);
        assertThat(jdbc.queryForObject("SELECT product_available FROM issue_refusals WHERE company_id = ?", Integer.class,
                company)).isEqualTo(25);
        assertThat(run()).isZero();
    }

    @Test
    void refusalCoveredByStockThatCameLaterIsNotAShortage() throws Exception {
        receive(x, "BX", 5, "A-01");
        receive(y, "BY", 10, "A-02");
        refusal(x, 9, 5, Instant.now().minus(3, ChronoUnit.HOURS));
        receive(x, "BX2", 10, "A-01"); // X now has 15 >= 9
        assertThat(run()).isZero();
    }

    @Test
    void refusalFollowedByASuccessfulIssueIsNotAShortage() throws Exception {
        receive(x, "BX", 5, "A-01");
        receive(y, "BY", 10, "A-02");
        refusal(x, 9, 5, Instant.now().minus(3, ChronoUnit.HOURS));
        post("WZ", x, "BX", 2, status().isOk()); // 3 left, still below 9, but the user got what fits
        assertThat(run()).isZero();
    }

    @Test
    void unrelatedNamesInOneGroupAreNoMovementHint() throws Exception {
        receive(x, "BX", 5, "A-01");
        UUID z = product("MA-Z");
        jdbc.update("UPDATE products SET name = 'Rękawice nitrylowe', group_name = 'Taśmy', unit_cost = 2.05, gtin = '59012340000028' WHERE id = ?", z);
        jdbc.update("UPDATE products SET gtin = '59012340000011' WHERE id = ?", x);
        receive(z, "BZ", 10, "A-03"); // same group, GTIN prefix, cost within 20 %: 0.55 without any name
        refusal(x, 9, 5, Instant.now());
        assertThat(run()).isZero();
        assertThat(hintCount()).isZero();
    }

    @Test
    void oneRefusalGivesAtMostOneHintPerSource() throws Exception {
        receive(x, "BX", 5, "A-01");
        receive(y, "BY", 10, "A-02");
        UUID y2 = similar("MA-5", "Taśma pakowa 48mm przezroczysta");
        UUID y3 = similar("MA-6", "Taśma pakowa 48mm szara");
        receive(y2, "BY2", 10, "A-02");
        receive(y3, "BY3", 10, "A-02");
        refusal(x, 9, 5, Instant.now());
        run();
        assertThat(hints("ISSUE_REFUSED")).hasSize(1);
        // the receipts of the other direction: Y refused, X1..X3 received recently without correction
        jdbc.update("DELETE FROM mixup_hints WHERE company_id = ?", company);
        jdbc.update("DELETE FROM issue_refusals WHERE company_id = ?", company);
        UUID r = product("MA-R");
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm biała', group_name = 'Taśmy', unit_cost = 2.05 WHERE id = ?", r);
        refusal(r, 7, 0, Instant.now().minus(1, ChronoUnit.DAYS));
        for (UUID rec : List.of(y, y2, y3)) {
            UUID d = document("PZ", "PZ/T/" + rec.toString().substring(0, 6), today.minusDays(2), "Alfa", null, rec, 12);
        }
        run();
        assertThat(hints("RECEIPT_ERROR")).hasSize(1);
    }

    @Test
    void rulesOnlyPairSimilarProductsInOneWarehouse() throws Exception {
        receive(x, "BX", 5, "A-01");
        String other = "M" + company.toString().substring(0, 5).toUpperCase();
        warehouse(company, other);
        receive(other, y, "BY", 10, "A-02"); // similar, but in another warehouse
        UUID z = product("MA-3");
        jdbc.update("UPDATE products SET name = 'Rękawice nitrylowe', group_name = 'Rękawice', unit_cost = 9 WHERE id = ?", z);
        receive(z, "BZ", 10, "A-03"); // same warehouse, unrelated
        refusal(x, 9, 5, Instant.now());
        assertThat(run()).isZero();
        assertThat(hintCount()).isZero();
    }

    @Test
    void companiesAreIsolated() throws Exception {
        receive(x, "BX", 5, "A-01");
        receive(y, "BY", 10, "A-02");
        refusal(x, 9, 5, Instant.now());
        // a second company with the same SKUs and names
        UUID c2 = UUID.randomUUID();
        plan(c2, true);
        UUID wh2 = warehouse(c2, "L" + c2.toString().substring(0, 6).toUpperCase());
        UUID x2 = UUID.randomUUID();
        UUID y2 = UUID.randomUUID();
        for (UUID[] p : new UUID[][]{{x2, null}, {y2, null}}) {
            boolean first = p[0] == x2;
            jdbc.update("""
                    INSERT INTO products (id, company_id, sku, name, group_name, unit_cost, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'Taśmy', 2.00, now(), now())""", p[0], c2, first ? "MA-1" : "MA-2",
                    first ? "Taśma pakowa 48mm brąz" : "Taśma pakowa 48mm przezr.");
        }
        for (UUID p : List.of(x2, y2)) {
            jdbc.update("""
                    INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received,
                                         on_hand, unit_cost)
                    VALUES (?, ?, ?, ?, 'B', now() - interval '40 days', 10, 10, 2.00)""", UUID.randomUUID(), c2, p, wh2);
        }
        jdbc.update("""
                INSERT INTO issue_refusals (id, company_id, warehouse_id, product_id, document_type, requested, available,
                                            product_available, at)
                VALUES (?, ?, ?, ?, 'WZ', 20, 10, 10, now())""", UUID.randomUUID(), c2, wh2, x2);
        assertThat(run()).isEqualTo(1);
        assertThat(rules.run(c2, today)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT surplus_product_id FROM mixup_hints WHERE company_id = ?", UUID.class,
                company)).isEqualTo(y);
        assertThat(jdbc.queryForObject("SELECT surplus_product_id FROM mixup_hints WHERE company_id = ?", UUID.class, c2))
                .isEqualTo(y2);
    }

    @Test
    void openHintNotDuplicatedOnSecondRun() throws Exception {
        receive(x, "BX", 5, "A-01");
        receive(y, "BY", 10, "A-02");
        refusal(x, 9, 5, Instant.now());
        assertThat(run()).isEqualTo(1);
        assertThat(run()).isZero();
        assertThat(hints("ISSUE_REFUSED")).hasSize(1);
        // a dismissed hint is not re-created the next night either
        jdbc.update("UPDATE mixup_hints SET status = 'DISMISSED' WHERE company_id = ?", company);
        assertThat(run()).isZero();
        assertThat(hintCount()).isEqualTo(1);
    }

    @Test
    void nothingIsPosted() throws Exception {
        receive(x, "BX", 5, "A-01");
        receive(y, "BY", 10, "A-02");
        refusal(x, 9, 5, Instant.now());
        String before = snapshot();
        assertThat(run()).isEqualTo(1);
        assertThat(snapshot()).isEqualTo(before);
    }

    private String snapshot() {
        return jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM stock_documents WHERE owner_company_id = ?) || '/'
                    || (SELECT count(*) FROM batch_movements m JOIN batches b ON b.id = m.batch_id WHERE b.seller_company_id = ?)
                    || '/' || (SELECT coalesce(sum(on_hand), 0) FROM batches WHERE seller_company_id = ?)""",
                String.class, company, company, company);
    }

    @Test
    void oldRefusalsArePurged() {
        refusal(x, 9, 5, Instant.now().minus(200, ChronoUnit.DAYS));
        refusal(x, 9, 5, Instant.now());
        run();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_refusals WHERE company_id = ?", Integer.class, company))
                .isEqualTo(1);
    }

    // ---------------------------------------------------------------- pair memory

    @Test
    void manualCompensationIsRememberedNotHinted() throws Exception {
        receive(x, "BX", 10, "A-01");
        receive(y, "BY", 10, "A-02");
        document("RW", "RW/T/1", today, null, null, x, 6);
        document("PW", "PW/T/1", today, null, null, y, 6);
        assertThat(run()).isZero();
        assertThat(hintCount()).isZero();
        assertThat(memoryCount("MANUAL_COMPENSATION")).isEqualTo(1);
        Map<String, Object> m = jdbc.queryForMap("SELECT * FROM mixup_pair_memory WHERE company_id = ?", company);
        assertThat(m.get("warehouse_id")).isEqualTo(whId);
        assertThat(m.get("product_a").toString()).isLessThan(m.get("product_b").toString());
        assertThat(run()).isZero();
        assertThat(memoryCount("MANUAL_COMPENSATION")).isEqualTo(1);
    }

    @Test
    void differentQuantitiesAreNotACompensation() throws Exception {
        document("RW", "RW/T/1", today, null, null, x, 6);
        document("PW", "PW/T/1", today, null, null, y, 5);
        run();
        assertThat(memoryCount("MANUAL_COMPENSATION")).isZero();
    }

    @Test
    void openingBalanceNeverMakesManualCompensationMemory() throws Exception {
        // the opening PW holds a line for Y of the same size as the RWs of X, plus 300 other products
        UUID opening = document("PW", "PW/T/0", today, null, null, y, 6);
        jdbc.update("UPDATE stock_documents SET opening_balance = TRUE, note = 'Bilans otwarcia' WHERE id = ?", opening);
        for (int i = 2; i <= 301; i++) {
            UUID p = product("OB-" + i);
            addLine(opening, i, p, 3 + i % 7, 0);
        }
        for (int i = 1; i <= 3; i++) {
            document("RW", "RW/T/" + i, today, null, null, x, 6);
        }
        assertThat(run()).isZero();
        assertThat(memoryCount("MANUAL_COMPENSATION")).isZero();
        // even unflagged, a document of 301 lines is no hand-made compensation
        jdbc.update("UPDATE stock_documents SET opening_balance = FALSE WHERE id = ?", opening);
        assertThat(run()).isZero();
        assertThat(memoryCount("MANUAL_COMPENSATION")).isZero();
    }

    @Test
    void rememberedPairAddsBonusToTheScore() throws Exception {
        receive(x, "BX", 5, "A-01");
        receive(y, "BY", 10, "A-02");
        refusal(x, 9, 5, Instant.now());
        run();
        double plain = ((BigDecimal) hints("ISSUE_REFUSED").getFirst().get("score")).doubleValue();
        assertThat(plain).isLessThanOrEqualTo(0.85);
        jdbc.update("DELETE FROM mixup_hints WHERE company_id = ?", company);
        document("RW", "RW/T/1", today, null, null, x, 6);
        document("PW", "PW/T/1", today, null, null, y, 6);
        run(); // remembers the pair
        jdbc.update("DELETE FROM mixup_hints WHERE company_id = ?", company);
        assertThat(run()).isEqualTo(1);
        double boosted = ((BigDecimal) hints("ISSUE_REFUSED").getFirst().get("score")).doubleValue();
        assertThat(boosted).isBetween(plain + 0.14, plain + 0.16);
    }

    @Test
    void scoreWithMemoryBonusIsCappedAtOne() throws Exception {
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm brąz', gtin = '59012340000011', unit_cost = 2.00 WHERE id = ?", x);
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm brąz', gtin = '59012340000028', unit_cost = 2.00 WHERE id = ?", y);
        receive(x, "BX", 5, "A-01");
        receive(y, "BY", 10, "A-01");
        document("RW", "RW/T/1", today, null, null, x, 6);
        document("PW", "PW/T/1", today, null, null, y, 6);
        refusal(x, 9, 5, Instant.now());
        assertThat(run()).isEqualTo(1);
        assertThat(((BigDecimal) hints("ISSUE_REFUSED").getFirst().get("score")).doubleValue()).isEqualTo(1.0);
    }

    @Test
    void receiptErrorWithCorrectionIsRemembered() throws Exception {
        UUID pz1 = document("PZ", "PZ/T/1", today.minusDays(2), "Hurtownia Alfa", null, x, 10);
        UUID w = similar("MA-W", "Taśma pakowa 48mm czarna");
        addLine(pz1, 2, w, 10, 0); // a second line of the same PZ that the PZK did not touch
        UUID pzk = document("PZK", "PZK/T/1", today.minusDays(1), "Hurtownia Alfa", "PZ/T/1", x, 10);
        jdbc.update("UPDATE stock_document_lines SET allocated = 5 WHERE document_id = ?", pzk);
        document("PZ", "PZ/T/2", today, "Hurtownia Alfa", null, y, 10);
        assertThat(run()).isZero();
        assertThat(hintCount()).isZero();
        assertThat(memoryCount("RECEIPT_CORRECTION")).isEqualTo(1); // (X, Y) only, not (W, Y)
        Map<String, Object> m = jdbc.queryForMap("SELECT * FROM mixup_pair_memory WHERE company_id = ?", company);
        assertThat(List.of(m.get("product_a"), m.get("product_b"))).containsExactlyInAnyOrder(x, y);
    }

    @Test
    void receiptWithoutCorrectionAndRefusalsOfY() throws Exception {
        document("PZ", "PZ/T/1", today.minusDays(2), "Hurtownia Alfa", null, x, 12);
        stockRow(x, 12);
        refusal(y, 7, 0, 0, Instant.now().minus(1, ChronoUnit.DAYS));
        run();
        List<Map<String, Object>> found = hints("RECEIPT_ERROR");
        assertThat(found).hasSize(1);
        assertThat(found.getFirst().get("shortage_product_id")).isEqualTo(y);
        assertThat(found.getFirst().get("surplus_product_id")).isEqualTo(x);
        assertThat(found.getFirst().get("shortage_qty")).isEqualTo(7);
        assertThat(found.getFirst().get("surplus_qty")).isEqualTo(12);
        assertThat(found.getFirst().get("status")).isEqualTo("NEW");
        assertThat(memoryCount("RECEIPT_CORRECTION")).isZero();
        assertThat(run()).isZero();
    }

    @Test
    void receiptErrorNeedsXStillInStock() throws Exception {
        document("PZ", "PZ/T/1", today.minusDays(2), "Hurtownia Alfa", null, x, 12);
        stockRow(x, 3); // most of it is gone: below Y's deficit of 7
        refusal(y, 7, 0, 0, Instant.now().minus(1, ChronoUnit.DAYS));
        run();
        assertThat(hints("RECEIPT_ERROR")).isEmpty();
    }

    @Test
    void receiptOlderThanTheLastIssueOfYIsNoError() throws Exception {
        document("PZ", "PZ/T/1", today.minusDays(2), "Hurtownia Alfa", null, x, 12);
        stockRow(x, 12);
        UUID by = stockRow(y, 2);
        usage(by, 1, 1); // Y was issued yesterday, after the receipt of X
        refusal(y, 7, 2, 2, Instant.now());
        run();
        assertThat(hints("RECEIPT_ERROR")).isEmpty();
    }

    @Test
    void correctedReceiptAndRefusalsOfYGiveNoReceiptError() throws Exception {
        document("PZ", "PZ/T/1", today.minusDays(2), "Hurtownia Alfa", null, x, 12);
        UUID pzk = document("PZK", "PZK/T/1", today.minusDays(1), "Hurtownia Alfa", "PZ/T/1", x, 12);
        jdbc.update("UPDATE stock_document_lines SET allocated = 5 WHERE document_id = ?", pzk);
        stockRow(x, 12);
        refusal(y, 7, 0, 0, Instant.now().minus(1, ChronoUnit.DAYS));
        run();
        assertThat(hints("RECEIPT_ERROR")).isEmpty();
    }

    // ---------------------------------------------------------------- REPEATED_PAIR

    @Test
    void repeatedPairInTwoConsecutiveStocktakes() {
        stocktakeHint(stocktake(today.minusDays(40), x, y), x, y);
        stocktakeHint(stocktake(today.minusDays(10), x, y), y, x); // same pair, any direction
        assertThat(run()).isEqualTo(1);
        List<Map<String, Object>> found = hints("REPEATED_PAIR");
        assertThat(found).hasSize(1);
        assertThat(found.getFirst().get("shortage_product_id")).isEqualTo(y);
        assertThat(found.getFirst().get("surplus_product_id")).isEqualTo(x);
        assertThat(found.getFirst().get("status")).isEqualTo("NEW");
        assertThat(run()).isZero();
    }

    @Test
    void cleanStocktakeBetweenBreaksTheRepeat() {
        stocktakeHint(stocktake(today.minusDays(40), x, y), x, y);
        stocktake(today.minusDays(25), x, y); // counted both products, found nothing
        stocktakeHint(stocktake(today.minusDays(10), x, y), x, y);
        assertThat(run()).isZero();
        assertThat(hints("REPEATED_PAIR")).isEmpty();
    }

    @Test
    void aStocktakeOfAnotherZoneIsNotACleanOneInBetween() {
        UUID other = product("MA-O");
        stocktakeHint(stocktake(today.minusDays(40), x, y), x, y);
        stocktake(today.minusDays(25), other); // neither X nor Y were in its scope
        stocktakeHint(stocktake(today.minusDays(10), x, y), x, y);
        assertThat(run()).isEqualTo(1);
        assertThat(hints("REPEATED_PAIR")).hasSize(1);
    }

    // ---------------------------------------------------------------- MIRRORED_USAGE

    @Test
    void mirroredUsageBreak() throws Exception {
        UUID bx = receive(x, "BX", 50, "A-01");
        UUID by = receive(y, "BY", 50, "A-02");
        usage(bx, 20, 10);
        usage(by, 20, 20);
        usage(bx, 5, 20);
        usage(by, 5, 10); // X doubles, Y halves, the sum stays 30
        usage(bx, 0, 100); // today is not in a window: the run is at night, the windows are full days
        assertThat(run()).isEqualTo(1);
        List<Map<String, Object>> found = hints("MIRRORED_USAGE");
        assertThat(found).hasSize(1);
        assertThat(found.getFirst().get("shortage_product_id")).isEqualTo(x);
        assertThat(found.getFirst().get("surplus_product_id")).isEqualTo(y);
        assertThat(found.getFirst().get("shortage_qty")).isEqualTo(10);
        assertThat(found.getFirst().get("surplus_qty")).isEqualTo(10);
    }

    @Test
    void mirroredUsageNeedsTheSumToStay() throws Exception {
        UUID bx = receive(x, "BX", 50, "A-01");
        UUID by = receive(y, "BY", 50, "A-02");
        usage(bx, 20, 10);
        usage(by, 20, 20);
        usage(bx, 5, 20);
        usage(by, 5, 2); // Y fell much more than X rose: demand really dropped
        assertThat(run()).isZero();
        assertThat(hints("MIRRORED_USAGE")).isEmpty();
    }

    @Test
    void lowVolumeUsageIsNoise() throws Exception {
        UUID bx = receive(x, "BX", 50, "A-01");
        UUID by = receive(y, "BY", 50, "A-02");
        usage(bx, 20, 1);
        usage(by, 20, 2);
        usage(bx, 5, 2); // 1 -> 2 and 2 -> 1
        usage(by, 5, 1);
        assertThat(run()).isZero();
        // each product needs the minimum on its own: 10 -> 20 against 4 -> 2 is not enough either
        jdbc.update("DELETE FROM batch_movements WHERE batch_id IN (?, ?)", bx, by);
        usage(bx, 20, 10);
        usage(by, 20, 8);
        usage(bx, 5, 20); // 18 -> 20: the sum holds, but Y's own earlier usage is below the minimum
        assertThat(run()).isZero();
        assertThat(hints("MIRRORED_USAGE")).isEmpty();
    }
}
