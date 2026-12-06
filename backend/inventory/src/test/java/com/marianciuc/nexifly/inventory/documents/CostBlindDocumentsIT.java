package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;

import tools.jackson.databind.JsonNode;

/**
 * C1: a role that cannot see cost (WAREHOUSE_OPERATOR) is shown a document without prices and costs and sends it
 * back without them; saving or posting must keep what a cost-visible role stored.
 */
class CostBlindDocumentsIT extends IntegrationTestBase {

    private static final String FOLIA = "Folia stretch 23 µm, 500 mm, 2,4 kg";
    private static final String FOLIA_GTIN = "5901234123457";
    private static final String TASMA = "Taśma pakowa 48 mm × 66 m, brązowa";

    @Autowired
    private JdbcTemplate jdbc;

    private JsonNode call(MockHttpServletRequestBuilder request, ResultMatcher expected) throws Exception {
        String body = mvc.perform(request).andExpect(expected).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return body.isBlank() ? null : JsonText.mapper().readTree(body);
    }

    private static MockHttpServletRequestBuilder supervisor(MockHttpServletRequestBuilder b) {
        return as(b, AGRO, "WAREHOUSE_SUPERVISOR", "SELL");
    }

    private static MockHttpServletRequestBuilder operator(MockHttpServletRequestBuilder b) {
        return as(b, AGRO, "WAREHOUSE_OPERATOR", "SELL");
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private static Map<String, Object> line(String id, String name, String gtin, String batchNo, int qty,
                                            String price) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("id", id);
        l.put("productName", name);
        l.put("shortName", name);
        l.put("gtin", gtin);
        l.put("unit", "szt.");
        l.put("batchNo", batchNo);
        l.put("quantity", qty);
        if (price != null) {
            l.put("price", price);
        }
        l.put("weightKgPerUnit", 2.0);
        return l;
    }

    private static Map<String, Object> doc(String type, String warehouse, List<Map<String, Object>> lines,
                                           List<Map<String, Object>> costs) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("type", type);
        d.put("warehouseCode", warehouse);
        d.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        d.put("lines", lines);
        if (costs != null) {
            d.put("costs", costs);
        }
        if ("PZ".equals(type)) {
            d.put("supplierName", "Stretch-Pol sp. z o.o.");
            d.put("supplierDocNo", "FV C1/1");
        }
        if ("RW".equals(type)) {
            d.put("reason", "DAMAGE");
        }
        if ("MM".equals(type)) {
            d.put("targetWarehouseCode", "WAW1");
            d.put("transport", "OWN");
        }
        return d;
    }

    private static List<Map<String, Object>> transport(String amount) {
        return List.of(Map.of("id", "c1", "kind", "TRANSPORT", "amount", amount, "key", "weight"));
    }

    private String save(MockHttpServletRequestBuilder as, Map<String, Object> input) throws Exception {
        return call(as.content(JsonText.write(input)), status().isOk()).get("id").asString();
    }

    private List<Map<String, Object>> storedLines(String docId) {
        return jdbc.queryForList("SELECT line_key, price, entered_price, unit_cost, allocated FROM stock_document_lines "
                + "WHERE document_id = ?::uuid ORDER BY line_no", docId);
    }

    private BigDecimal price(String docId, String lineKey) {
        return storedLines(docId).stream().filter(r -> lineKey.equals(r.get("line_key"))).findFirst().orElseThrow()
                .get("price") instanceof BigDecimal p ? p : null;
    }

    private String costsJson(String docId) {
        return jdbc.queryForObject("SELECT costs::text FROM stock_documents WHERE id = ?::uuid", String.class, docId);
    }

    private BigDecimal batchCost(String warehouse, String batchNo) {
        return jdbc.queryForObject("SELECT b.unit_cost FROM batches b JOIN warehouses w ON w.id = b.warehouse_id "
                + "WHERE w.code = ? AND b.batch_no = ?", BigDecimal.class, warehouse, batchNo);
    }

    private static int cmp(BigDecimal a, String b) {
        return a.compareTo(new BigDecimal(b));
    }

    // ------------------------------------------------------------------ PZ

    @Test
    void operatorSaveKeepsPricesAndCostsOfASupervisorPzDraft() throws Exception {
        String batch = unique("C1S");
        String id = save(supervisor(put("/api/v1/inventory/documents/drafts")),
                doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 10, "10.50")), transport("50.00")));
        assertThat(price(id, "l1")).isEqualByComparingTo("10.50");

        // the operator's copy has no price, no costs; the client sends it back as it is, with a changed quantity
        Map<String, Object> blind = doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 12, null)), null);
        blind.put("id", id);
        JsonNode saved = call(operator(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(blind)),
                status().isOk());
        assertThat(saved.get("lines").get(0).has("price")).isFalse();
        assertThat(price(id, "l1")).isEqualByComparingTo("10.50");
        assertThat(costsJson(id)).contains("TRANSPORT").contains("50.00");
        assertThat(cmp((BigDecimal) storedLines(id).get(0).get("allocated"), "50.00")).isZero();
    }

    @Test
    void operatorPostKeepsPricesCostsAndBatchCost() throws Exception {
        String batch = unique("C1P");
        String id = save(supervisor(put("/api/v1/inventory/documents/drafts")),
                doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 10, "10.50")), transport("50.00")));
        // an operator reopens and saves, then posts - both without prices and costs
        Map<String, Object> blind = doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 10, null)), null);
        blind.put("id", id);
        call(operator(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(blind)), status().isOk());
        JsonNode posted = call(operator(post("/api/v1/inventory/documents")).content(JsonText.write(blind)),
                status().isOk());
        assertThat(posted.get("status").asString()).isEqualTo("POSTED");

        assertThat(price(id, "l1")).isEqualByComparingTo("10.50");
        assertThat(costsJson(id)).contains("50.00");
        // 10.50 + 50.00 / 10 = 15.50 per unit
        assertThat(batchCost("SZC1", batch)).isEqualByComparingTo("15.50");
        assertThat(jdbc.queryForObject("SELECT value FROM stock_documents WHERE id = ?::uuid", BigDecimal.class, id))
                .isEqualByComparingTo("155.00");
    }

    @Test
    void operatorPostDirectlyWithoutPriceKeepsTheStoredDraftPrice() throws Exception {
        String batch = unique("C1D");
        String id = save(supervisor(put("/api/v1/inventory/documents/drafts")),
                doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 4, "8.00")), null));
        Map<String, Object> blind = doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 4, null)), null);
        blind.put("id", id);
        call(operator(post("/api/v1/inventory/documents")).content(JsonText.write(blind)), status().isOk());
        assertThat(batchCost("SZC1", batch)).isEqualByComparingTo("8.00");
    }

    @Test
    void lineMatchedWithoutAnIdFallsBackToProductAndBatch() throws Exception {
        String batch = unique("C1F");
        Map<String, Object> l = line("l1", FOLIA, FOLIA_GTIN, batch, 5, "9.00");
        String product = jdbc.queryForObject("SELECT id::text FROM products WHERE gtin = ? AND company_id = ?",
                String.class, FOLIA_GTIN, AGRO);
        l.put("productId", product);
        String id = save(supervisor(put("/api/v1/inventory/documents/drafts")), doc("PZ", "SZC1", List.of(l), null));
        Map<String, Object> blindLine = line("", FOLIA, FOLIA_GTIN, batch, 5, null);
        blindLine.put("productId", product);
        Map<String, Object> blind = doc("PZ", "SZC1", List.of(blindLine), null);
        blind.put("id", id);
        call(operator(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(blind)), status().isOk());
        assertThat(storedLines(id)).hasSize(1);
        assertThat(price(id, storedLines(id).get(0).get("line_key").toString())).isEqualByComparingTo("9.00");
    }

    @Test
    void editedRemovedAndAddedLinesByTheOperator() throws Exception {
        String b1 = unique("C1A");
        String b2 = unique("C1B");
        String b3 = unique("C1C");
        String id = save(supervisor(put("/api/v1/inventory/documents/drafts")), doc("PZ", "SZC1",
                List.of(line("l1", FOLIA, FOLIA_GTIN, b1, 10, "10.00"), line("l2", TASMA, null, b2, 20, "2.00")),
                transport("30.00")));
        // l1 edited (quantity), l2 removed, l3 new with a price the operator typed; the others carry no price
        Map<String, Object> blind = doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, b1, 7, null),
                line("l3", TASMA, null, b3, 3, "2.75")), null);
        blind.put("id", id);
        call(operator(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(blind)), status().isOk());
        assertThat(storedLines(id)).hasSize(2);
        assertThat(price(id, "l1")).isEqualByComparingTo("10.00");
        assertThat(price(id, "l3")).isEqualByComparingTo("2.75");
        assertThat(costsJson(id)).contains("30.00");
    }

    @Test
    void newLineWithoutPriceByTheOperatorIs422AndNothingIsSaved() throws Exception {
        String b1 = unique("C1Z");
        String b2 = unique("C1Y");
        String id = save(supervisor(put("/api/v1/inventory/documents/drafts")), doc("PZ", "SZC1",
                List.of(line("l1", FOLIA, FOLIA_GTIN, b1, 10, "10.00")), null));
        Map<String, Object> blind = doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, b1, 10, null),
                line("l9", TASMA, null, b2, 3, null)), null);
        blind.put("id", id);
        JsonNode error = call(operator(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(blind)),
                status().isUnprocessableContent());
        assertThat(error.get("code").asString()).isEqualTo("DOCUMENT_INVALID");
        assertThat(error.get("errors").toString()).contains("\"row\"").contains("\"price\"");
        assertThat(storedLines(id)).hasSize(1);
        assertThat(price(id, "l1")).isEqualByComparingTo("10.00");
    }

    @Test
    void aRoleThatSeesCostStillChangesPriceAndClearsCosts() throws Exception {
        String batch = unique("C1V");
        String id = save(supervisor(put("/api/v1/inventory/documents/drafts")),
                doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 10, "10.50")), transport("50.00")));
        Map<String, Object> changed = doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 10, "11.00")),
                List.of());
        changed.put("id", id);
        call(supervisor(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(changed)), status().isOk());
        assertThat(price(id, "l1")).isEqualByComparingTo("11.00");
        assertThat(costsJson(id)).doesNotContain("TRANSPORT");

        // a price sent by the cost-blind role for a stored line is ignored: it cannot see what it would overwrite
        changed.put("lines", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 10, "12.00")));
        call(operator(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(changed)), status().isOk());
        assertThat(price(id, "l1")).isEqualByComparingTo("11.00");
    }

    // ------------------------------------------------------------------ issue-type drafts

    @Test
    void operatorSaveKeepsPricesOfWzMmAndRwDrafts() throws Exception {
        String batch = unique("C1W");
        // stock the batch so that the lines are valid
        save(supervisor(post("/api/v1/inventory/documents")),
                doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 50, "4.00")), null));
        for (String type : List.of("WZ", "MM", "RW")) {
            String id = save(supervisor(put("/api/v1/inventory/documents/drafts")),
                    doc(type, "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 5, "4.00")), null));
            Map<String, Object> blind = doc(type, "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 6, null)), null);
            blind.put("id", id);
            call(operator(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(blind)), status().isOk());
            assertThat(price(id, "l1")).as(type).isEqualByComparingTo("4.00");
        }
    }

    @Test
    void operatorPostOfAWzDraftBooksAtBatchCostAndKeepsTheDocument() throws Exception {
        String batch = unique("C1X");
        save(supervisor(post("/api/v1/inventory/documents")),
                doc("PZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 50, "4.00")), null));
        String id = save(supervisor(put("/api/v1/inventory/documents/drafts")),
                doc("WZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 5, "4.00")), null));
        Map<String, Object> blind = doc("WZ", "SZC1", List.of(line("l1", FOLIA, FOLIA_GTIN, batch, 5, null)), null);
        blind.put("id", id);
        JsonNode posted = call(operator(post("/api/v1/inventory/documents")).content(JsonText.write(blind)),
                status().isOk());
        assertThat(posted.get("status").asString()).isEqualTo("POSTED");
        assertThat(price(id, "l1")).isEqualByComparingTo("4.00");
        assertThat(batchCost("SZC1", batch)).isEqualByComparingTo("4.00");
        assertThat(new ArrayList<>(storedLines(id))).hasSize(1);
    }
}
