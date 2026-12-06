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
        jdbc.update("""
                INSERT INTO issue_refusals (id, company_id, warehouse_id, product_id, document_type, requested, available, at)
                VALUES (?, ?, ?, ?, 'WZ', ?, ?, ?)""", UUID.randomUUID(), company, whId, product, requested, available,
                Timestamp.from(at));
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

    UUID stocktake(LocalDate postedOn) {
        UUID id = UUID.randomUUID();
        Instant at = postedOn.atTime(10, 0).atZone(NexlifyTime.ZONE).toInstant();
        jdbc.update("""
                INSERT INTO stocktakes (id, owner_company_id, warehouse_id, number, status, started_at, posted_at)
                VALUES (?, ?, ?, ?, 'POSTED', ?, ?)""", id, company, whId, "INW/T/" + id, Timestamp.from(at),
                Timestamp.from(at));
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
        Map<String, Object> r = jdbc.queryForMap("SELECT * FROM issue_refusals WHERE company_id = ?", company);
        assertThat(r.get("product_id")).isEqualTo(x);
        assertThat(r.get("warehouse_id")).isEqualTo(whId);
        assertThat(r.get("document_type")).isEqualTo("WZ");
        assertThat(r.get("requested")).isEqualTo(9);
        assertThat(r.get("available")).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE owner_company_id = ?", Integer.class,
                company)).isEqualTo(docsBefore);
        assertThat(jdbc.queryForObject("SELECT on_hand FROM batches WHERE offer_id = ?", Integer.class, x)).isEqualTo(5);
    }

    private void mvcPost(String type, UUID product, String batchNo, int qty) throws Exception {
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
        mvc.perform(owner(post("/api/v1/inventory/documents")).content(JsonText.write(doc)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("DOCUMENT_INVALID"));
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
        run(); // remembers the pair (and creates nothing else: the refusal hint is the one asked for below)
        jdbc.update("DELETE FROM mixup_hints WHERE company_id = ?", company);
        assertThat(run()).isEqualTo(1);
        double boosted = ((BigDecimal) hints("ISSUE_REFUSED").getFirst().get("score")).doubleValue();
        assertThat(boosted).isBetween(plain + 0.14, plain + 0.16);
    }

    @Test
    void receiptErrorWithCorrectionIsRemembered() throws Exception {
        document("PZ", "PZ/T/1", today.minusDays(2), "Hurtownia Alfa", null, x, 10);
        document("PZK", "PZK/T/1", today.minusDays(1), "Hurtownia Alfa", "PZ/T/1", null, 0);
        document("PZ", "PZ/T/2", today, "Hurtownia Alfa", null, y, 10);
        assertThat(run()).isZero();
        assertThat(hintCount()).isZero();
        assertThat(memoryCount("RECEIPT_CORRECTION")).isEqualTo(1);
    }

    @Test
    void receiptWithoutCorrectionAndRefusalsOfY() throws Exception {
        document("PZ", "PZ/T/1", today.minusDays(2), "Hurtownia Alfa", null, x, 12);
        refusal(y, 7, 0, Instant.now().minus(1, ChronoUnit.DAYS));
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

    // ---------------------------------------------------------------- REPEATED_PAIR

    @Test
    void repeatedPairInTwoConsecutiveStocktakes() {
        stocktakeHint(stocktake(today.minusDays(40)), x, y);
        stocktakeHint(stocktake(today.minusDays(10)), y, x); // same pair, any direction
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
        stocktakeHint(stocktake(today.minusDays(40)), x, y);
        stocktake(today.minusDays(25)); // clean
        stocktakeHint(stocktake(today.minusDays(10)), x, y);
        assertThat(run()).isZero();
        assertThat(hints("REPEATED_PAIR")).isEmpty();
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
}
