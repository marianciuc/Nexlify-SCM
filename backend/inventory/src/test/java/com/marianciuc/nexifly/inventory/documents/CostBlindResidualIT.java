package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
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

import tools.jackson.databind.JsonNode;

/** R2: a caller that cannot see cost cannot change or zero prices and costs of a stored draft (rulings a-e). */
class CostBlindResidualIT extends IntegrationTestBase {

    @Autowired
    JdbcTemplate jdbc;

    UUID company;
    String wh;
    UUID product;
    UUID other;

    @BeforeEach
    void fresh() throws Exception {
        company = UUID.randomUUID();
        wh = "RB" + company.toString().substring(0, 6).toUpperCase();
        call(sup(post("/api/v1/warehouses")).content("{\"code\":\"%s\",\"name\":\"M %s\",\"address\":\"ul. T 1\"}"
                .formatted(wh, wh)), status().is2xxSuccessful());
        product = prod("KUB-1", "Kubek", "4006381333931");
        other = prod("KUB-2", "Talerz", "4006381333948");
        jdbc.update("INSERT INTO product_units (product_id, unit_code, factor, gtin) VALUES (?, 'karton', 12, NULL)",
                product);
    }

    UUID prod(String sku, String name, String gtin) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, company_id, sku, name, gtin, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, now(), now())", id, company, sku, name, gtin);
        return id;
    }

    MockHttpServletRequestBuilder sup(MockHttpServletRequestBuilder b) {
        return as(b, company, "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR", "");
    }

    MockHttpServletRequestBuilder op(MockHttpServletRequestBuilder b) {
        return as(b, company, "WAREHOUSE_OPERATOR", "");
    }

    JsonNode call(MockHttpServletRequestBuilder request, ResultMatcher expected) throws Exception {
        String body = mvc.perform(request).andExpect(expected).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return body.isBlank() ? null : JsonText.mapper().readTree(body);
    }

    Map<String, Object> line(String id, UUID prod, String unit, int qty, String price, String batch) {
        Map<String, Object> l = new LinkedHashMap<>();
        if (id != null) {
            l.put("id", id);
        }
        l.put("productId", prod.toString());
        if (unit != null) {
            l.put("unit", unit);
        }
        l.put("batchNo", batch);
        l.put("quantity", qty);
        if (price != null) {
            l.put("price", price);
        }
        return l;
    }

    Map<String, Object> pz(String id, List<Map<String, Object>> lines, List<Map<String, Object>> costs) {
        Map<String, Object> d = new LinkedHashMap<>();
        if (id != null) {
            d.put("id", id);
        }
        d.put("type", "PZ");
        d.put("warehouseCode", wh);
        d.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        d.put("supplierName", "Dostawca");
        d.put("supplierDocNo", "FV 1");
        d.put("lines", lines);
        if (costs != null) {
            d.put("costs", costs);
        }
        return d;
    }

    static List<Map<String, Object>> transport(String amount) {
        return List.of(Map.of("id", "c1", "kind", "TRANSPORT", "amount", amount, "key", "value"));
    }

    String draft(Map<String, Object> d) throws Exception {
        return call(sup(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(d)), status().isOk())
                .get("id").asString();
    }

    JsonNode opSave(Map<String, Object> d, ResultMatcher expected) throws Exception {
        return call(op(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(d)), expected);
    }

    JsonNode opPost(Map<String, Object> d, ResultMatcher expected) throws Exception {
        return call(op(post("/api/v1/inventory/documents")).content(JsonText.write(d)), expected);
    }

    BigDecimal storedPrice(String docId, String key) {
        return jdbc.queryForObject("SELECT price FROM stock_document_lines WHERE document_id = ?::uuid AND line_key = ?",
                BigDecimal.class, docId, key);
    }

    String costs(String docId) {
        return jdbc.queryForObject("SELECT costs FROM stock_documents WHERE id = ?::uuid", String.class, docId);
    }

    BigDecimal batchCost(String batch) {
        return jdbc.queryForObject("SELECT unit_cost FROM batches WHERE offer_id = ? AND batch_no = ?", BigDecimal.class,
                product, batch);
    }

    // a ----------------------------------------------------------------------------------------------------

    @Test
    void aPriceSentForAStoredLineIsIgnoredOnSaveAndPost() throws Exception {
        String id = draft(pz(null, List.of(line("l1", product, "szt.", 10, "10.00", "A-1")), null));
        opSave(pz(id, List.of(line("l1", product, "szt.", 10, "1.00", "A-1")), null), status().isOk());
        assertThat(storedPrice(id, "l1")).isEqualByComparingTo("10.00");
        opPost(pz(id, List.of(line("l1", product, "szt.", 10, "0", "A-1")), null), status().isOk());
        assertThat(storedPrice(id, "l1")).isEqualByComparingTo("10.00");
        assertThat(batchCost("A-1")).isEqualByComparingTo("10.00");
    }

    // b ----------------------------------------------------------------------------------------------------

    @Test
    void storedCostsSurviveNullEmptyAndAnyPayloadFromACostBlindCaller() throws Exception {
        String id = draft(pz(null, List.of(line("l1", product, "szt.", 10, "10.00", "B-1")), transport("50.00")));
        opSave(pz(id, List.of(line("l1", product, "szt.", 10, null, "B-1")), null), status().isOk());
        assertThat(costs(id)).contains("50.00");
        opSave(pz(id, List.of(line("l1", product, "szt.", 10, null, "B-1")), List.of()), status().isOk());
        assertThat(costs(id)).contains("50.00");
        opSave(pz(id, List.of(line("l1", product, "szt.", 10, null, "B-1")), transport("1.00")), status().isOk());
        assertThat(costs(id)).contains("50.00").doesNotContain("1.00");
        opPost(pz(id, List.of(line("l1", product, "szt.", 10, null, "B-1")), List.of()), status().isOk());
        assertThat(costs(id)).contains("50.00");
        assertThat(batchCost("B-1")).isEqualByComparingTo("15.00");
    }

    // c ----------------------------------------------------------------------------------------------------

    @Test
    void aLineWithoutStoredMatchAndWithoutPriceIs422OnSaveAndPost() throws Exception {
        String id = draft(pz(null, List.of(line("l1", product, "szt.", 10, "10.00", "C-1")), null));
        List<Map<String, Object>> cases = List.of(
                // another product on the same line id
                pz(id, List.of(line("l1", other, "szt.", 10, null, "C-1")), null),
                // removed and re-added without an id and without a product to match by
                pz(id, List.of(Map.of("batchNo", "C-1", "quantity", 10, "productName", "Kubek", "unit", "szt.")), null),
                // a unit that is not configured for the product
                pz(id, List.of(line("l1", product, "paleta", 10, null, "C-1")), null));
        for (Map<String, Object> c : cases) {
            JsonNode save = opSave(c, status().isUnprocessableContent());
            assertThat(save.get("code").asString()).isEqualTo("DOCUMENT_INVALID");
            assertThat(save.get("errors").toString()).contains("\"price\"");
            opPost(c, status().isUnprocessableContent());
        }
        // "paleta" is a dictionary unit that this product does not have: the conversion is impossible, not merely odd
        assertThat(jdbc.queryForObject("SELECT count(*) FROM units WHERE code = 'paleta'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_units WHERE product_id = ? AND unit_code = 'paleta'",
                Integer.class, product)).isZero();
        JsonNode unit = opSave(cases.get(2), status().isUnprocessableContent());
        assertThat(unit.get("detail").asString()).contains("cannot be converted");
        assertThat(storedPrice(id, "l1")).isEqualByComparingTo("10.00");
    }

    // d ----------------------------------------------------------------------------------------------------

    @Test
    void newLinesAndNewDocumentsOfACostBlindCaller() throws Exception {
        // a typed price on a new line is accepted, an explicit 0 as well
        String id = draft(pz(null, List.of(line("l1", product, "szt.", 10, "10.00", "D-1")), null));
        opSave(pz(id, List.of(line("l1", product, "szt.", 10, null, "D-1"), line("l2", other, "szt.", 2, "3.50", "D-2"),
                line("l3", other, "szt.", 1, "0", "D-3")), null), status().isOk());
        assertThat(storedPrice(id, "l1")).isEqualByComparingTo("10.00");
        assertThat(storedPrice(id, "l2")).isEqualByComparingTo("3.50");
        assertThat(storedPrice(id, "l3")).isEqualByComparingTo("0");
        // a brand-new document: no price on a PZ line is 422, on save and on post, a typed one is fine
        Map<String, Object> noPrice = pz(null, List.of(line("l1", product, "szt.", 5, null, "D-4")), null);
        JsonNode err = opSave(noPrice, status().isUnprocessableContent());
        assertThat(err.get("code").asString()).isEqualTo("DOCUMENT_INVALID");
        opPost(noPrice, status().isUnprocessableContent());
        opPost(pz(null, List.of(line("l1", product, "szt.", 5, "2.00", "D-4")), null), status().isOk());
        assertThat(batchCost("D-4")).isEqualByComparingTo("2.00");
    }

    // e ----------------------------------------------------------------------------------------------------

    @Test
    void aChangedUnitConvertsTheStoredPriceSoTheBasePriceStays() throws Exception {
        String id = draft(pz(null, List.of(line("l1", product, "szt.", 12, "2.00", "E-1")), null));
        // the operator switches the line to cartons: 12 pieces at 2.00 = 1 carton at 24.00
        opSave(pz(id, List.of(line("l1", product, "karton", 1, null, "E-1")), null), status().isOk());
        assertThat(storedPrice(id, "l1")).isEqualByComparingTo("24.0000");
        opPost(pz(id, List.of(line("l1", product, "karton", 1, null, "E-1")), null), status().isOk());
        assertThat(batchCost("E-1")).isEqualByComparingTo("2.00");
    }

    // C1 with an additional unit ---------------------------------------------------------------------------

    @Test
    void cartonLineKeepsItsPriceThroughOperatorSaveAndPost() throws Exception {
        String id = draft(pz(null, List.of(line("l1", product, "karton", 2, "24.00", "F-1")), transport("12.00")));
        opSave(pz(id, List.of(line("l1", product, "karton", 3, null, "F-1")), null), status().isOk());
        assertThat(storedPrice(id, "l1")).isEqualByComparingTo("24.00");
        JsonNode posted = opPost(pz(id, List.of(line("l1", product, "karton", 3, null, "F-1")), null), status().isOk());
        assertThat(posted.get("status").asString()).isEqualTo("POSTED");
        Map<String, Object> row = jdbc.queryForMap("SELECT quantity, price, entered_quantity, entered_price, entered_unit "
                + "FROM stock_document_lines WHERE document_id = ?::uuid", id);
        assertThat(row.get("quantity")).isEqualTo(36);
        assertThat(row.get("entered_unit")).isEqualTo("karton");
        assertThat((BigDecimal) row.get("entered_price")).isEqualByComparingTo("24.00");
        assertThat((BigDecimal) row.get("price")).isEqualByComparingTo("2.00");
        // 3 cartons x 24.00 = 72.00 + 12.00 transport over 36 pieces
        assertThat(batchCost("F-1")).isEqualByComparingTo("2.3333");
    }

    // R3 ---------------------------------------------------------------------------------------------------

    String type(String docId) {
        return jdbc.queryForObject("SELECT type FROM stock_documents WHERE id = ?::uuid", String.class, docId);
    }

    @Test
    void aCostBlindCallerCannotChangeTheTypeOfAnExistingDraft() throws Exception {
        String id = draft(pz(null, List.of(line("l1", product, "szt.", 10, "10.00", "G-1")), transport("50.00")));
        for (String type : List.of("PW", "WZ", "RW")) {
            Map<String, Object> d = pz(id, List.of(line("l1", product, "szt.", 10, null, "G-1")), null);
            d.put("type", type);
            d.put("reason", "DAMAGE");
            JsonNode save = opSave(d, status().isUnprocessableContent());
            assertThat(save.get("code").asString()).isEqualTo("DOCUMENT_INVALID");
            assertThat(save.get("errors").toString()).contains("\"field\":\"reason\"").contains("\"message\":\"type\"")
                    .doesNotContain("\"row\"");
            // PW and RW are supervisor-level documents: the operator is refused for the role before the type is looked at
            opPost(d, "WZ".equals(type) ? status().isUnprocessableContent() : status().isForbidden());
        }
        assertThat(type(id)).isEqualTo("PZ");
        assertThat(costs(id)).contains("50.00");
        assertThat(storedPrice(id, "l1")).isEqualByComparingTo("10.00");
        // and back as PZ nothing was lost
        opSave(pz(id, List.of(line("l1", product, "szt.", 10, null, "G-1")), null), status().isOk());
        assertThat(costs(id)).contains("50.00");
    }

    @Test
    void aWzDraftCannotBecomeAPzByACostBlindCaller() throws Exception {
        Map<String, Object> wz = pz(null, List.of(line("l1", product, "szt.", 3, "0", "H-1")), null);
        wz.put("type", "WZ");
        String id = draft(wz);
        Map<String, Object> asPz = pz(id, List.of(line("l1", product, "szt.", 3, null, "H-1")), null);
        JsonNode err = opSave(asPz, status().isUnprocessableContent());
        assertThat(err.toString()).contains("\"message\":\"type\"");
        opPost(asPz, status().isUnprocessableContent());
        assertThat(type(id)).isEqualTo("WZ");
    }

    @Test
    void aSupervisorStillChangesTheTypeOfADraft() throws Exception {
        String id = draft(pz(null, List.of(line("l1", product, "szt.", 10, "10.00", "I-1")), null));
        Map<String, Object> d = pz(id, List.of(line("l1", product, "szt.", 10, "10.00", "I-1")), null);
        d.put("type", "PW");
        d.put("reason", "OTHER");
        call(sup(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(d)), status().isOk());
        assertThat(type(id)).isEqualTo("PW");
    }

    @Test
    void aKeyedLineThatMatchesNoStoredKeyIsNewEvenWithTheSameProductAndBatch() throws Exception {
        String id = draft(pz(null, List.of(line("l1", product, "szt.", 10, "10.00", "J-1")), null));
        opSave(pz(id, List.of(line("l1", product, "szt.", 10, null, "J-1"),
                line("l2", product, "szt.", 4, "3.00", "J-1")), null), status().isOk());
        assertThat(storedPrice(id, "l1")).isEqualByComparingTo("10.00");
        assertThat(storedPrice(id, "l2")).isEqualByComparingTo("3.00");
        // without a price the fresh key is a new line without price
        opSave(pz(id, List.of(line("l1", product, "szt.", 10, null, "J-1"),
                line("l7", product, "szt.", 4, null, "J-1")), null), status().isUnprocessableContent());
        // a key of a stored line with another product is a new line too: a typed price counts, none is refused
        opSave(pz(id, List.of(line("l1", other, "szt.", 10, "5.00", "J-1")), null), status().isOk());
        assertThat(storedPrice(id, "l1")).isEqualByComparingTo("5.00");
    }

    @Test
    void aLineWithoutAKeyStillMatchesByProductAndBatch() throws Exception {
        String id = draft(pz(null, List.of(line("l1", product, "szt.", 10, "10.00", "K-1")), null));
        opSave(pz(id, List.of(line(null, product, "szt.", 12, null, "K-1")), null), status().isOk());
        assertThat(jdbc.queryForObject("SELECT price FROM stock_document_lines WHERE document_id = ?::uuid",
                BigDecimal.class, id)).isEqualByComparingTo("10.00");
    }
}
