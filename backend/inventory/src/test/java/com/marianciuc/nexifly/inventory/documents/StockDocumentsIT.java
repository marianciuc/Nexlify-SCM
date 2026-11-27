package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;

import tools.jackson.databind.JsonNode;

class StockDocumentsIT extends IntegrationTestBase {

    private static final String FOLIA = "Folia stretch 23 µm, 500 mm, 2,4 kg";
    private static final String FOLIA_GTIN = "5901234123457";
    private static final String TASMA = "Taśma pakowa 48 mm × 66 m, brązowa";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private com.marianciuc.nexifly.inventory.stock.InitialStockPort initialStock;

    // ------------------------------------------------------------------ helpers

    private JsonNode call(MockHttpServletRequestBuilder request, ResultMatcher expected) throws Exception {
        String body = mvc.perform(request).andExpect(expected).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return body.isBlank() ? null : JsonText.mapper().readTree(body);
    }

    private static String json(Object value) {
        return JsonText.write(value);
    }

    private static String today() {
        return LocalDate.now(NexlifyTime.ZONE).toString();
    }

    private static String uniqueBatch(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private static Map<String, Object> line(String id, String product, String gtin, String batchNo, int qty,
                                            String price, double weight) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("id", id);
        l.put("productName", product);
        l.put("shortName", product);
        l.put("gtin", gtin);
        l.put("unit", "szt.");
        l.put("batchNo", batchNo);
        l.put("expiresAt", null);
        l.put("quantity", qty);
        l.put("price", price);
        l.put("weightKgPerUnit", weight);
        return l;
    }

    private static Map<String, Object> doc(String type, String warehouse, List<Map<String, Object>> lines,
                                           List<Map<String, Object>> costs) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("type", type);
        d.put("warehouseCode", warehouse);
        d.put("date", today());
        d.put("lines", lines);
        d.put("costs", costs);
        if ("PZ".equals(type)) {
            d.put("supplierName", "Stretch-Pol sp. z o.o.");
            d.put("supplierDocNo", "FV IT/1");
        }
        return d;
    }

    private JsonNode postPz(String warehouse, String batchNo, int qty, String price, String transport) throws Exception {
        List<Map<String, Object>> costs = transport == null ? List.of()
                : List.of(Map.of("id", "c1", "kind", "TRANSPORT", "amount", transport, "key", "weight"));
        return call(warehouse(post("/api/v1/inventory/documents"))
                .content(json(doc("PZ", warehouse, List.of(line("l1", FOLIA, FOLIA_GTIN, batchNo, qty, price, 2.0)), costs))),
                status().isOk());
    }

    private JsonNode batchByNo(String warehouse, String batchNo) throws Exception {
        JsonNode list = call(warehouse(get("/api/v1/inventory/batches").param("warehouse", warehouse)), status().isOk());
        return StreamSupport.stream(list.spliterator(), false)
                .filter(b -> b.get("batchNo").asString().equals(batchNo)).findFirst().orElseThrow();
    }

    private int outboxCount(String eventType, String aggregateId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE event_type = ? AND aggregate_id = ?::uuid",
                Integer.class, eventType, aggregateId);
    }

    private static MockHttpServletRequestBuilder operatorOnly(MockHttpServletRequestBuilder b) {
        return as(b, AGRO, "WAREHOUSE_OPERATOR", "SELL");
    }

    // ------------------------------------------------------------------ batches

    @Test
    void batchListMatchesTheFrontendShape() throws Exception {
        JsonNode f = batchByNo("SZC1", "F-2611-07");
        for (String field : List.of("id", "batchNo", "productName", "gtin", "warehouseCode", "warehouseName", "receiptNo",
                "receivedAt", "supplierName", "expiresAt", "location", "received", "onHand", "blocked", "unitCost",
                "status", "movements")) {
            assertThat(f.has(field)).as(field).isTrue();
        }
        assertThat(f.get("productName").asString()).isEqualTo(FOLIA);
        assertThat(f.get("warehouseName").asString()).isEqualTo("Magazyn Szczecin");
        assertThat(f.get("receiptNo").asString()).isEqualTo("PZ/SZC1/2026/11/0042");
        assertThat(f.get("received").asInt()).isEqualTo(1200);
        assertThat(f.get("unitCost").asString()).isEqualTo("13.03");
        assertThat(f.get("status").asString()).isEqualTo("ACTIVE");
        JsonNode movements = f.get("movements");
        assertThat(movements.size()).isGreaterThanOrEqualTo(3);
        assertThat(movements.get(0).get("documentType").asString()).isEqualTo("PZ");
        assertThat(movements.get(0).get("quantity").asInt()).isEqualTo(1200);
        assertThat(movements.get(2).get("orderNo").asString()).isEqualTo("ZAM/2026/11/0131");
        assertThat(movements.get(2).get("buyerName").asString()).startsWith("Hurtownia Bałtyk");
        assertThat(movements.get(0).has("orderNo")).isFalse();

        JsonNode tape = batchByNo("SZC1", "T-2611-02");
        assertThat(tape.has("expiresAt")).isTrue();
        assertThat(tape.get("expiresAt").isNull()).isTrue();

        JsonNode byId = call(warehouse(get("/api/v1/inventory/batches/{id}", f.get("id").asString())), status().isOk());
        assertThat(byId.get("batchNo").asString()).isEqualTo("F-2611-07");
        JsonNode byNumber = call(warehouse(get("/api/v1/inventory/batches/{id}", "T-2611-02")), status().isOk());
        assertThat(byNumber.get("warehouseCode").asString()).isEqualTo("SZC1");
    }

    @Test
    void foreignBatchIsNotFound() throws Exception {
        call(warehouse(get("/api/v1/inventory/batches/{id}", "40000000-0000-0000-0000-000000000004")),
                status().isNotFound());
        call(buyer(get("/api/v1/inventory/batches")), status().isForbidden());
    }

    @Test
    void blockingRespectsOnHandAndShowsTheReason() throws Exception {
        String batchNo = uniqueBatch("BLK");
        postPz("SZC1", batchNo, 20, "5.00", null);
        String id = batchByNo("SZC1", batchNo).get("id").asString();

        call(warehouse(post("/api/v1/inventory/batches/{id}/block", id))
                .content(json(Map.of("quantity", 5, "reason", "Kontrola jakości", "note", "nieszczelne"))),
                status().isNoContent());

        JsonNode batch = call(warehouse(get("/api/v1/inventory/batches/{id}", id)), status().isOk());
        assertThat(batch.get("blocked").asInt()).isEqualTo(5);
        assertThat(batch.get("blockReason").asString()).isEqualTo("Kontrola jakości — nieszczelne");

        // blocked stock is not issuable: 20 on hand − 5 blocked = 15 available
        Map<String, Object> rw = doc("RW", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batchNo, 16, "5.00", 2.0)), List.of());
        rw.put("reason", "DAMAGE");
        JsonNode error = call(warehouse(post("/api/v1/inventory/documents")).content(json(rw)),
                status().isUnprocessableContent());
        assertThat(error.get("code").asString()).isEqualTo("DOCUMENT_INVALID");
    }

    // ------------------------------------------------------------------ documents

    @Test
    void documentJournalAndDetailMatchTheFrontendShape() throws Exception {
        JsonNode list = call(warehouse(get("/api/v1/inventory/documents")), status().isOk());
        JsonNode pz = StreamSupport.stream(list.spliterator(), false)
                .filter(d -> !d.get("number").isNull() && "PZ/SZC1/2026/11/0042".equals(d.get("number").asString()))
                .findFirst().orElseThrow();
        for (String field : List.of("id", "number", "type", "status", "warehouseCode", "date", "costs", "counterparty",
                "lines", "value", "createdBy", "postedAt", "postedBy", "supplierName", "supplierDocNo")) {
            assertThat(pz.has(field)).as(field).isTrue();
        }
        assertThat(pz.get("value").asString()).isEqualTo("21400.00");
        assertThat(pz.get("costs").size()).isEqualTo(2);
        JsonNode l1 = pz.get("lines").get(0);
        assertThat(l1.get("allocated").asString()).isEqualTo("752.00");
        assertThat(l1.get("unitCost").asString()).isEqualTo("13.03");
        assertThat(l1.get("weightKgPerUnit").asDouble()).isEqualTo(2.4);

        JsonNode draft = StreamSupport.stream(list.spliterator(), false)
                .filter(d -> "DRAFT".equals(d.get("status").asString()) && "PZ".equals(d.get("type").asString()))
                .findFirst().orElseThrow();
        assertThat(draft.has("number")).isTrue();
        assertThat(draft.get("number").isNull()).isTrue();
        assertThat(draft.has("postedAt")).isFalse();

        JsonNode detail = call(warehouse(get("/api/v1/inventory/documents/{id}", pz.get("id").asString())), status().isOk());
        List<String> related = new ArrayList<>();
        detail.get("related").forEach(r -> related.add(r.get("kind").asString() + ":" + r.get("number").asString()));
        assertThat(related).contains("transfer:MM/SZC1/2026/11/0009", "issue:WZ/SZC1/2026/11/0305",
                "correction:PZK/SZC1/2026/11/0003");

        JsonNode wz = call(warehouse(get("/api/v1/inventory/documents/{id}", "49030000-0000-0000-0000-000000000003")),
                status().isOk());
        assertThat(wz.get("autoCreated").get("tripNo").asString()).isEqualTo("TR-0412");
        assertThat(wz.get("related").get(0).get("kind").asString()).isEqualTo("receipt");
    }

    @Test
    void postingPzCreatesBatchMovementAndEvents() throws Exception {
        String batchNo = uniqueBatch("PZ");
        JsonNode posted = postPz("SZC1", batchNo, 100, "10.00", "50.00");

        assertThat(posted.get("status").asString()).isEqualTo("POSTED");
        assertThat(posted.get("number").asString()).matches("PZ/SZC1/\\d{4}/\\d{2}/\\d{4}");
        assertThat(posted.get("value").asString()).isEqualTo("1050.00");
        JsonNode line = posted.get("lines").get(0);
        assertThat(line.get("allocated").asString()).isEqualTo("50.00");
        assertThat(line.get("unitCost").asString()).isEqualTo("10.50");
        assertThat(line.get("value").asString()).isEqualTo("1050.00");

        JsonNode batch = batchByNo("SZC1", batchNo);
        assertThat(batch.get("onHand").asInt()).isEqualTo(100);
        assertThat(batch.get("received").asInt()).isEqualTo(100);
        assertThat(batch.get("unitCost").asString()).isEqualTo("10.50");
        assertThat(batch.get("receiptNo").asString()).isEqualTo(posted.get("number").asString());
        assertThat(batch.get("movements").size()).isEqualTo(1);
        assertThat(batch.get("movements").get(0).get("balanceAfter").asInt()).isEqualTo(100);

        String docId = posted.get("id").asString();
        assertThat(outboxCount("GoodsReceiptPosted", docId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'StockReceived' "
                + "AND payload::text LIKE ?", Integer.class, "%" + batchNo + "%")).isEqualTo(1);
        String received = jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE event_type = 'StockReceived' "
                + "AND payload::text LIKE ?", String.class, "%" + batchNo + "%");
        assertThat(received).contains("\"offerId\"").contains("\"productId\"");
    }

    @Test
    void issueBeyondAvailableIsRejectedAndWithinItIsBooked() throws Exception {
        String batchNo = uniqueBatch("WZ");
        postPz("SZC1", batchNo, 10, "4.00", null);

        Map<String, Object> wz = doc("WZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batchNo, 11, "0", 2.0)), List.of());
        JsonNode error = call(warehouse(post("/api/v1/inventory/documents")).content(json(wz)),
                status().isUnprocessableContent());
        assertThat(error.get("code").asString()).isEqualTo("DOCUMENT_INVALID");
        Map<String, String> fields = new LinkedHashMap<>();
        error.get("errors").forEach(e -> fields.put(e.get("field").asString(), e.get("message").asString()));
        assertThat(fields).containsEntry("row", "1").containsEntry("reason", "quantity");

        wz.put("lines", List.of(line("l1", FOLIA, FOLIA_GTIN, batchNo, 4, "0", 2.0)));
        JsonNode posted = call(warehouse(post("/api/v1/inventory/documents")).content(json(wz)), status().isOk());
        assertThat(posted.get("lines").get(0).get("price").asString()).isEqualTo("4.00");
        assertThat(posted.get("value").asString()).isEqualTo("16.00");

        JsonNode batch = batchByNo("SZC1", batchNo);
        assertThat(batch.get("onHand").asInt()).isEqualTo(6);
        JsonNode last = batch.get("movements").get(1);
        assertThat(last.get("documentType").asString()).isEqualTo("WZ");
        assertThat(last.get("quantity").asInt()).isEqualTo(-4);
        assertThat(last.get("balanceAfter").asInt()).isEqualTo(6);

        // consumed batch → 409 BATCH_ALREADY_CONSUMED
        wz.put("lines", List.of(line("l1", FOLIA, FOLIA_GTIN, batchNo, 6, "0", 2.0)));
        call(warehouse(post("/api/v1/inventory/documents")).content(json(wz)), status().isOk());
        wz.put("lines", List.of(line("l1", FOLIA, FOLIA_GTIN, batchNo, 1, "0", 2.0)));
        JsonNode consumed = call(warehouse(post("/api/v1/inventory/documents")).content(json(wz)), status().isConflict());
        assertThat(consumed.get("code").asString()).isEqualTo("BATCH_ALREADY_CONSUMED");
        assertThat(batchByNo("SZC1", batchNo).get("status").asString()).isEqualTo("CONSUMED");
    }

    @Test
    void transferMovesStockBetweenOwnWarehouses() throws Exception {
        String batchNo = uniqueBatch("MM");
        postPz("SZC1", batchNo, 30, "6.00", null);
        Map<String, Object> mm = doc("MM", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batchNo, 12, "0", 2.0)), List.of());
        mm.put("targetWarehouseCode", "WAW1");
        mm.put("transport", "OWN");
        JsonNode posted = call(warehouse(post("/api/v1/inventory/documents")).content(json(mm)), status().isOk());
        assertThat(posted.get("counterparty").asString()).isEqualTo("SZC1 → WAW1 (przesunięcie)");
        assertThat(posted.get("targetWarehouseCode").asString()).isEqualTo("WAW1");

        assertThat(batchByNo("SZC1", batchNo).get("onHand").asInt()).isEqualTo(18);
        JsonNode moved = batchByNo("WAW1", batchNo);
        assertThat(moved.get("onHand").asInt()).isEqualTo(12);
        assertThat(moved.get("unitCost").asString()).isEqualTo("6.00");
        assertThat(moved.get("movements").get(0).get("documentType").asString()).isEqualTo("MM");

        mm.put("targetWarehouseCode", "SZC1");
        JsonNode error = call(warehouse(post("/api/v1/inventory/documents")).content(json(mm)),
                status().isUnprocessableContent());
        assertThat(error.get("errors").get(0).get("message").asString()).isEqualTo("target");
    }

    @Test
    void draftUpsertThenPostThenImmutable() throws Exception {
        String batchNo = uniqueBatch("DR");
        Map<String, Object> input = doc("PZ", "SZC1", List.of(line("l1", TASMA, null, batchNo, 50, "1.55", 0.2)), List.of());
        JsonNode draft = call(warehouse(put("/api/v1/inventory/documents/drafts")).content(json(input)), status().isOk());
        assertThat(draft.get("status").asString()).isEqualTo("DRAFT");
        assertThat(draft.get("number").isNull()).isTrue();
        String id = draft.get("id").asString();

        input.put("id", id);
        input.put("lines", List.of(line("l1", TASMA, null, batchNo, 60, "1.55", 0.2)));
        JsonNode updated = call(warehouse(put("/api/v1/inventory/documents/drafts")).content(json(input)), status().isOk());
        assertThat(updated.get("id").asString()).isEqualTo(id);
        assertThat(updated.get("lines").size()).isEqualTo(1);
        assertThat(updated.get("lines").get(0).get("quantity").asInt()).isEqualTo(60);
        assertThat(updated.get("value").asString()).isEqualTo("93.00");

        JsonNode posted = call(warehouse(post("/api/v1/inventory/documents")).content(json(input)), status().isOk());
        assertThat(posted.get("id").asString()).isEqualTo(id);
        assertThat(posted.get("status").asString()).isEqualTo("POSTED");
        assertThat(batchByNo("SZC1", batchNo).get("onHand").asInt()).isEqualTo(60);

        JsonNode again = call(warehouse(put("/api/v1/inventory/documents/drafts")).content(json(input)), status().isConflict());
        assertThat(again.get("code").asString()).isEqualTo("DOCUMENT_ALREADY_POSTED");
        call(warehouse(post("/api/v1/inventory/documents")).content(json(input)), status().isConflict());
    }

    @Test
    void cancelDraftAndReversePostedIssue() throws Exception {
        Map<String, Object> input = doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, uniqueBatch("CX"), 5, "1.00", 2.0)), List.of());
        String draftId = call(warehouse(put("/api/v1/inventory/documents/drafts")).content(json(input)), status().isOk())
                .get("id").asString();
        call(warehouse(post("/api/v1/inventory/documents/{id}/cancel", draftId)).content(json(Map.of("reason", "duplikat"))),
                status().isNoContent());
        JsonNode cancelled = call(warehouse(get("/api/v1/inventory/documents/{id}", draftId)), status().isOk());
        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        JsonNode twice = call(warehouse(post("/api/v1/inventory/documents/{id}/cancel", draftId)), status().isConflict());
        assertThat(twice.get("code").asString()).isEqualTo("STOCK_DOCUMENT_INVALID_TRANSITION");

        String batchNo = uniqueBatch("ST");
        postPz("SZC1", batchNo, 40, "2.00", null);
        Map<String, Object> rw = doc("RW", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batchNo, 15, "0", 2.0)), List.of());
        rw.put("reason", "DAMAGE");
        JsonNode posted = call(warehouse(post("/api/v1/inventory/documents")).content(json(rw)), status().isOk());
        assertThat(posted.get("counterparty").asString()).isEqualTo("uszkodzenie");
        assertThat(batchByNo("SZC1", batchNo).get("onHand").asInt()).isEqualTo(25);

        call(operatorOnly(post("/api/v1/inventory/documents/{id}/cancel", posted.get("id").asString())), status().isForbidden());
        call(warehouse(post("/api/v1/inventory/documents/{id}/cancel", posted.get("id").asString())), status().isNoContent());
        JsonNode batch = batchByNo("SZC1", batchNo);
        assertThat(batch.get("onHand").asInt()).isEqualTo(40);
        assertThat(batch.get("movements").size()).isEqualTo(3);
    }

    @Test
    void rolesAndPeriodAreEnforced() throws Exception {
        Map<String, Object> rw = doc("RW", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, "F-2611-07", 1, "0", 2.0)), List.of());
        JsonNode forbidden = call(operatorOnly(post("/api/v1/inventory/documents")).content(json(rw)), status().isForbidden());
        assertThat(forbidden.get("code").asString()).isEqualTo("STOCK_DOCUMENT_FORBIDDEN");

        Map<String, Object> old = doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, uniqueBatch("OLD"), 1, "1.00", 2.0)), List.of());
        String period = LocalDate.now(NexlifyTime.ZONE).minusMonths(2).toString();
        old.put("date", period);
        JsonNode closed = call(warehouse(post("/api/v1/inventory/documents")).content(json(old)),
                status().isUnprocessableContent());
        assertThat(closed.get("code").asString()).isEqualTo("COSTING_PERIOD_CLOSED");
        assertThat(closed.get("errors").get(0).get("message").asString()).isEqualTo(period.substring(0, 7));

        call(warehouse(post("/api/v1/inventory/documents")).content(json(doc("PZ", "SZC1", List.of(), List.of()))),
                status().isUnprocessableContent());
    }

    @Test
    void costCorrectionRevaluesTheBatchesOfThePz() throws Exception {
        String a = uniqueBatch("KA");
        String b = uniqueBatch("KB");
        JsonNode pz = call(warehouse(post("/api/v1/inventory/documents")).content(json(doc("PZ", "SZC1", List.of(
                line("l1", FOLIA, FOLIA_GTIN, a, 100, "10.00", 3.0),
                line("l2", FOLIA, FOLIA_GTIN, b, 100, "10.00", 1.0)), List.of()))), status().isOk());

        Map<String, Object> pzk = new LinkedHashMap<>();
        pzk.put("type", "PZK");
        pzk.put("warehouseCode", "SZC1");
        pzk.put("date", today());
        pzk.put("refDocNo", pz.get("number").asString());
        pzk.put("correction", Map.of("costKind", "TRANSPORT", "amount", "+40.00", "key", "weight"));
        pzk.put("lines", List.of());
        pzk.put("costs", List.of());

        JsonNode draft = call(warehouse(put("/api/v1/inventory/documents/drafts")).content(json(pzk)), status().isOk());
        assertThat(draft.get("value").asString()).isEqualTo("40.00");
        assertThat(batchByNo("SZC1", a).get("pendingCostDelta").asString()).isEqualTo("0.30");

        pzk.put("id", draft.get("id").asString());
        JsonNode posted = call(warehouse(post("/api/v1/inventory/documents")).content(json(pzk)), status().isOk());
        assertThat(posted.get("lines").get(0).get("allocated").asString()).isEqualTo("30.00");
        assertThat(posted.get("lines").get(0).get("unitCost").asString()).isEqualTo("10.30");
        JsonNode batchA = batchByNo("SZC1", a);
        assertThat(batchA.get("unitCost").asString()).isEqualTo("10.30");
        assertThat(batchA.get("costCorrections").asInt()).isEqualTo(1);
        assertThat(batchA.has("pendingCostDelta")).isFalse();
        assertThat(batchByNo("SZC1", b).get("unitCost").asString()).isEqualTo("10.10");
        assertThat(outboxCount("CostAdjusted", posted.get("id").asString())).isEqualTo(2);

        JsonNode detail = call(warehouse(get("/api/v1/inventory/documents/{id}", pz.get("id").asString())), status().isOk());
        assertThat(detail.get("related").get(0).get("kind").asString()).isEqualTo("correction");
    }

    @Test
    void initialStockPortCreatesANumberedPzDraftThatKeepsItsNumberWhenPosted() throws Exception {
        String batchNo = uniqueBatch("INIT");
        String number = initialStock.createReceiptDraft(AGRO, UUID.fromString("30000000-0000-0000-0000-000000000001"),
                UUID.fromString("10000000-0000-0000-0000-000000000003"), 24, batchNo, LocalDate.of(2028, 1, 31), "B-01-01",
                new java.math.BigDecimal("12.50"));
        assertThat(number).matches("PZ/POZ1/\\d{4}/\\d{2}/\\d{4}");

        JsonNode list = call(warehouse(get("/api/v1/inventory/documents")), status().isOk());
        JsonNode draft = StreamSupport.stream(list.spliterator(), false)
                .filter(d -> !d.get("number").isNull() && d.get("number").asString().equals(number)).findFirst().orElseThrow();
        assertThat(draft.get("status").asString()).isEqualTo("DRAFT");
        assertThat(draft.get("lines").get(0).get("productName").asString()).isEqualTo(FOLIA);
        assertThat(draft.get("value").asString()).isEqualTo("300.00");

        Map<String, Object> input = doc("PZ", "POZ1", List.of(line("l1", FOLIA, FOLIA_GTIN, batchNo, 24, "12.50", 1.06)), List.of());
        input.put("id", draft.get("id").asString());
        JsonNode posted = call(warehouse(post("/api/v1/inventory/documents")).content(json(input)), status().isOk());
        assertThat(posted.get("number").asString()).isEqualTo(number);
        assertThat(batchByNo("POZ1", batchNo).get("onHand").asInt()).isEqualTo(24);
    }

    // ------------------------------------------------------------------ stocktakes

    @Test
    void stocktakeCountAndPostAdjustsQuantities() throws Exception {
        String batchNo = uniqueBatch("INW");
        postPz("POZ1", batchNo, 50, "3.00", null);

        Map<String, Object> start = new LinkedHashMap<>();
        start.put("warehouseCode", "POZ1");
        start.put("zoneId", null);
        start.put("blind", true);
        start.put("counterName", "Ewa Lis");
        JsonNode sheet = call(warehouse(post("/api/v1/inventory/stocktakes")).content(json(start)), status().isOk());
        assertThat(sheet.get("status").asString()).isEqualTo("COUNTING");
        assertThat(sheet.get("number").asString()).startsWith("INW/POZ1/");
        assertThat(sheet.has("zoneId")).isTrue();
        String id = sheet.get("id").asString();

        call(warehouse(post("/api/v1/inventory/stocktakes/{id}/post", id)), status().isConflict());

        Map<String, Integer> counts = new LinkedHashMap<>();
        String mine = null;
        for (JsonNode l : sheet.get("lines")) {
            assertThat(l.has("counted")).isTrue();
            assertThat(l.get("counted").isNull()).isTrue();
            boolean isMine = l.get("batchNo").asString().equals(batchNo);
            if (isMine) {
                mine = l.get("id").asString();
                assertThat(l.get("expected").asInt()).isEqualTo(50);
            }
            counts.put(l.get("id").asString(), isMine ? 45 : l.get("expected").asInt());
        }
        assertThat(mine).isNotNull();
        JsonNode counted = call(warehouse(put("/api/v1/inventory/stocktakes/{id}/counts", id))
                .content(json(Map.of("counts", counts))), status().isOk());
        assertThat(counted.get("status").asString()).isEqualTo("COUNTED");

        JsonNode recount = call(warehouse(post("/api/v1/inventory/stocktakes/{id}/recount", id)).content("{}"), status().isOk());
        assertThat(recount.get("status").asString()).isEqualTo("COUNTING");
        call(warehouse(put("/api/v1/inventory/stocktakes/{id}/counts", id)).content(json(Map.of("counts", Map.of(mine, 45)))),
                status().isOk());

        call(operatorOnly(post("/api/v1/inventory/stocktakes/{id}/post", id)), status().isForbidden());
        JsonNode posted = call(warehouse(post("/api/v1/inventory/stocktakes/{id}/post", id)), status().isOk());
        assertThat(posted.get("status").asString()).isEqualTo("POSTED");
        assertThat(posted.get("posted").get("differences").asInt()).isEqualTo(1);
        assertThat(posted.get("posted").get("value").asString()).isEqualTo("-15.00");

        JsonNode batch = batchByNo("POZ1", batchNo);
        assertThat(batch.get("onHand").asInt()).isEqualTo(45);
        JsonNode last = batch.get("movements").get(batch.get("movements").size() - 1);
        assertThat(last.get("documentType").asString()).isEqualTo("INW");
        assertThat(last.get("quantity").asInt()).isEqualTo(-5);

        JsonNode docs = call(warehouse(get("/api/v1/inventory/documents")), status().isOk());
        JsonNode inw = StreamSupport.stream(docs.spliterator(), false)
                .filter(d -> !d.get("number").isNull() && d.get("number").asString().equals(posted.get("number").asString()))
                .findFirst().orElseThrow();
        assertThat(inw.get("type").asString()).isEqualTo("INW");
        assertThat(inw.get("value").asString()).isEqualTo("-15.00");

        JsonNode list = call(warehouse(get("/api/v1/inventory/stocktakes")), status().isOk());
        assertThat(StreamSupport.stream(list.spliterator(), false).map(s -> s.get("number").asString()))
                .contains("INW/SZC1/2026/11/0004", posted.get("number").asString());
    }

    @Test
    void seededStocktakeShowsCountedSheet() throws Exception {
        JsonNode s = call(warehouse(get("/api/v1/inventory/stocktakes/{id}", "49040000-0000-0000-0000-000000000001")),
                status().isOk());
        assertThat(s.get("status").asString()).isEqualTo("COUNTED");
        assertThat(s.get("zoneId").asString()).isEqualTo("SZC1-A");
        assertThat(s.get("lines").size()).isEqualTo(s.get("positions").asInt());
        JsonNode posted = call(warehouse(get("/api/v1/inventory/stocktakes/{id}", "49040000-0000-0000-0000-000000000002")),
                status().isOk());
        assertThat(posted.get("posted").get("value").asString()).isEqualTo("0.00");
    }
}
