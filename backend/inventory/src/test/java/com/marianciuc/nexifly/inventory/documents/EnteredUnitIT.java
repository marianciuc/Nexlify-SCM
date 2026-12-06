package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;

import tools.jackson.databind.JsonNode;

/** Document lines entered in an additional unit (carton = 12 szt.) of a warehouse-only company. */
class EnteredUnitIT extends IntegrationTestBase {

    static final String ROLES = "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR";
    static final String CARTON_GTIN = "5901234123457";

    @Autowired
    JdbcTemplate jdbc;

    UUID company;
    String wh;
    UUID product;

    @BeforeEach
    void freshCompany() throws Exception {
        company = UUID.randomUUID();
        wh = "EU" + company.toString().substring(0, 6).toUpperCase();
        call(as(post("/api/v1/warehouses"), company, ROLES, "")
                .content("{\"code\":\"%s\",\"name\":\"Magazyn %s\",\"address\":\"ul. Testowa 1\"}".formatted(wh, wh)),
                status().is2xxSuccessful());
        product = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO products (id, company_id, sku, name, gtin, created_at, updated_at)
                VALUES (?, ?, 'KUB-1', 'Kubek', '4006381333931', now(), now())""", product, company);
        jdbc.update("INSERT INTO product_units (product_id, unit_code, factor, gtin) VALUES (?, 'karton', 12, ?)",
                product, CARTON_GTIN);
    }

    JsonNode call(MockHttpServletRequestBuilder request, ResultMatcher expected) throws Exception {
        String body = mvc.perform(request).andExpect(expected).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return body.isBlank() ? null : JsonText.mapper().readTree(body);
    }

    Map<String, Object> line(String gtin, String unit, int qty, String price, String batchNo) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("id", "l1");
        if (gtin == null) {
            l.put("productId", product.toString());
        } else {
            l.put("gtin", gtin);
            l.put("productName", "nieznany");
        }
        if (unit != null) {
            l.put("unit", unit);
        }
        l.put("batchNo", batchNo);
        l.put("quantity", qty);
        l.put("price", price);
        return l;
    }

    JsonNode post(String type, Map<String, Object> line, ResultMatcher expected) throws Exception {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("type", type);
        d.put("warehouseCode", wh);
        d.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        d.put("lines", List.of(line));
        d.put("costs", List.of());
        if ("PZ".equals(type)) {
            d.put("supplierName", "Dostawca");
            d.put("supplierDocNo", "FV 1");
        }
        return call(as(post("/api/v1/inventory/documents"), company, ROLES, "").content(JsonText.write(d)), expected);
    }

    int onHand() {
        return jdbc.queryForObject("SELECT COALESCE(SUM(on_hand), 0) FROM batches WHERE offer_id = ?", Integer.class,
                product);
    }

    Map<String, Object> storedLine(JsonNode posted) {
        return jdbc.queryForMap("""
                SELECT quantity, price, unit_cost, entered_quantity, entered_unit, entered_price, unit, value
                FROM stock_document_lines WHERE document_id = ?::uuid""", posted.get("id").asString());
    }

    @Test
    void pzInCartonsStoresBaseAndEntered() throws Exception {
        JsonNode posted = post("PZ", line(null, "karton", 3, "24.00", "B-1"), status().isOk());
        assertThat(onHand()).isEqualTo(36);
        Map<String, Object> stored = storedLine(posted);
        assertThat(stored.get("quantity")).isEqualTo(36);
        assertThat(stored.get("entered_quantity")).isEqualTo(3);
        assertThat(stored.get("entered_unit")).isEqualTo("karton");
        assertThat((BigDecimal) stored.get("price")).isEqualByComparingTo("2.0000");
        assertThat((BigDecimal) stored.get("unit_cost")).isEqualByComparingTo("2.00");
        assertThat((BigDecimal) stored.get("value")).isEqualByComparingTo("72.00");
        assertThat(posted.get("value").asString()).isEqualTo("72.00");
        assertThat((BigDecimal) stored.get("entered_price")).isEqualByComparingTo("24.00");
        JsonNode view = posted.get("lines").get(0);
        assertThat(view.get("quantity").asInt()).isEqualTo(36);
        assertThat(view.get("enteredQuantity").asInt()).isEqualTo(3);
        assertThat(view.get("enteredUnit").asString()).isEqualTo("karton");
        assertThat(view.get("enteredUnitLabel").asString()).isEqualTo("karton");
        assertThat(view.get("enteredPrice").asString()).isEqualTo("24.00");
        assertThat(jdbc.queryForObject("SELECT unit_cost FROM products WHERE id = ?", BigDecimal.class, product))
                .isEqualByComparingTo("2.0000");
    }

    @Test
    void pdfShowsEnteredQuantity() throws Exception {
        JsonNode posted = post("PZ", line(null, "karton", 3, "24.00", "B-2"), status().isOk());
        byte[] pdf = mvc.perform(as(get("/api/v1/inventory/documents/{id}/pdf", posted.get("id").asString()), company,
                        ROLES, "").accept(org.springframework.http.MediaType.APPLICATION_PDF))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        PdfReader reader = new PdfReader(pdf);
        String text = new PdfTextExtractor(reader).getTextFromPage(1);
        assertThat(text).contains("3 karton");
    }

    @Test
    void lineMatchedByUnitGtinDefaultsToThatUnit() throws Exception {
        JsonNode posted = post("PZ", line(CARTON_GTIN, null, 2, "24.00", "B-3"), status().isOk());
        assertThat(onHand()).isEqualTo(24);
        Map<String, Object> stored = storedLine(posted);
        assertThat(stored.get("entered_quantity")).isEqualTo(2);
        assertThat(stored.get("entered_unit")).isEqualTo("karton");
    }

    @Test
    void ownGtinAndBlankUnitStayBase() throws Exception {
        JsonNode posted = post("PZ", line("4006381333931", null, 5, "2.00", "B-4"), status().isOk());
        assertThat(onHand()).isEqualTo(5);
        assertThat(storedLine(posted).get("entered_unit")).isNull();
    }

    @Test
    void unitNotConfiguredForTheProductIs422() throws Exception {
        post("PZ", line(null, "paleta", 1, "24.00", "B-5"), status().isUnprocessableContent());
        assertThat(onHand()).isZero();
    }

    @Test
    void legacyFreeTextUnitIsBase() throws Exception {
        JsonNode posted = post("PZ", line(null, "rolka", 4, "2.00", "B-6"), status().isOk());
        assertThat(onHand()).isEqualTo(4);
        assertThat(storedLine(posted).get("entered_unit")).isNull();
    }

    @Test
    void wzInCartonsIssuesBaseQuantity() throws Exception {
        post("PZ", line(null, "karton", 3, "24.00", "B-7"), status().isOk());
        JsonNode wz = post("WZ", line(null, "karton", 1, "0", "B-7"), status().isOk());
        assertThat(onHand()).isEqualTo(24);
        Map<String, Object> stored = storedLine(wz);
        assertThat(stored.get("quantity")).isEqualTo(12);
        assertThat(stored.get("entered_quantity")).isEqualTo(1);
    }

    // ------------------------------------------------------------------ money

    JsonNode postDoc(String type, List<Map<String, Object>> lines, List<Map<String, Object>> costs,
                     Map<String, Object> extra, ResultMatcher expected) throws Exception {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("type", type);
        d.put("warehouseCode", wh);
        d.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        d.put("lines", lines);
        d.put("costs", costs);
        if ("PZ".equals(type)) {
            d.put("supplierName", "Dostawca");
            d.put("supplierDocNo", "FV 1");
        }
        d.putAll(extra);
        return call(as(post("/api/v1/inventory/documents"), company, ROLES, "").content(JsonText.write(d)), expected);
    }

    Map<String, Object> lineNo(String id, Map<String, Object> l) {
        l.put("id", id);
        return l;
    }

    BigDecimal batchUnitCost(String batchNo) {
        return jdbc.queryForObject("SELECT unit_cost FROM batches WHERE offer_id = ? AND batch_no = ?", BigDecimal.class,
                product, batchNo);
    }

    @Test
    void sub_groszBasePriceKeepsTheExactLineValue() throws Exception {
        JsonNode posted = post("PZ", line(null, "karton", 1, "10.00", "B-10"), status().isOk());
        Map<String, Object> stored = storedLine(posted);
        assertThat(stored.get("quantity")).isEqualTo(12);
        assertThat((BigDecimal) stored.get("value")).isEqualByComparingTo("10.00");
        assertThat((BigDecimal) stored.get("entered_price")).isEqualByComparingTo("10.00");
        assertThat(posted.get("value").asString()).isEqualTo("10.00");
        assertThat(batchUnitCost("B-10")).isEqualByComparingTo("0.8333");
        assertThat(posted.get("lines").get(0).get("value").asString()).isEqualTo("10.00");
    }

    @Test
    void threeCartonsAt25AreWorth75() throws Exception {
        JsonNode posted = post("PZ", line(null, "karton", 3, "25.00", "B-11"), status().isOk());
        assertThat((BigDecimal) storedLine(posted).get("value")).isEqualByComparingTo("75.00");
        assertThat(posted.get("value").asString()).isEqualTo("75.00");
        assertThat(batchUnitCost("B-11")).isEqualByComparingTo("2.0833");
    }

    @Test
    void additionalCostIsAllocatedOnExactLineValues() throws Exception {
        Map<String, Object> carton = lineNo("l1", line(null, "karton", 1, "10.00", "B-12"));
        Map<String, Object> base = lineNo("l2", line(null, "szt", 5, "2.00", "B-13"));
        Map<String, Object> cost = new LinkedHashMap<>();
        cost.put("id", "c1");
        cost.put("kind", "TRANSPORT");
        cost.put("amount", "7.00");
        cost.put("key", "value");
        JsonNode posted = postDoc("PZ", List.of(carton, base), List.of(cost), Map.of(), status().isOk());
        assertThat(posted.get("value").asString()).isEqualTo("27.00");
        BigDecimal goods = BigDecimal.ZERO;
        BigDecimal allocated = BigDecimal.ZERO;
        BigDecimal values = BigDecimal.ZERO;
        for (JsonNode l : posted.get("lines")) {
            allocated = allocated.add(new BigDecimal(l.get("allocated").asString()));
            values = values.add(new BigDecimal(l.get("value").asString()));
        }
        assertThat(allocated).isEqualByComparingTo("7.00");
        assertThat(values).isEqualByComparingTo("27.00");
        assertThat(onHand()).isEqualTo(17);
    }

    @Test
    void weightTypedPerCartonIsStoredPerBaseUnitSoLandedCostFollowsTheWeight() throws Exception {
        Map<String, Object> carton = lineNo("l1", line(null, "karton", 2, "24.00", "B-W1"));
        carton.put("weightKgPerUnit", 12.0); // per carton
        Map<String, Object> base = lineNo("l2", line(null, "szt", 6, "2.00", "B-W2"));
        base.put("weightKgPerUnit", 1.0);
        Map<String, Object> cost = new LinkedHashMap<>();
        cost.put("id", "c1");
        cost.put("kind", "TRANSPORT");
        cost.put("amount", "30.00");
        cost.put("key", "weight");
        JsonNode posted = postDoc("PZ", List.of(carton, base), List.of(cost), Map.of(), status().isOk());
        assertThat(jdbc.queryForObject("SELECT weight_kg_per_unit FROM stock_document_lines WHERE document_id = ?::uuid "
                + "AND line_key = 'l1'", BigDecimal.class, posted.get("id").asString())).isEqualByComparingTo("1.0000");
        // 24 base units x 1 kg and 6 x 1 kg: the cost is split 24 : 6
        assertThat(posted.get("lines").get(0).get("allocated").asString()).isEqualTo("24.00");
        assertThat(posted.get("lines").get(1).get("allocated").asString()).isEqualTo("6.00");
    }

    @Test
    void issuePdfPrintsTheCostPerEnteredUnitNextToACartonQuantity() throws Exception {
        post("PZ", line(null, "karton", 5, "30.00", "B-P1"), status().isOk()); // 2.50 per base unit
        for (String type : List.of("WZ", "RW")) {
            JsonNode issue = postDoc(type, List.of(line(null, "karton", 2, "0", "B-P1")), List.of(),
                    "RW".equals(type) ? Map.of("reason", "DAMAGE") : Map.of(), status().isOk());
            String text = pdfText(issue.get("id").asString());
            assertThat(text).as(type).contains("2 karton").contains("30.00").contains("60.00").doesNotContain("2.50");
        }
    }

    @Test
    void baseOnlyDocumentIsCostedAsBefore() throws Exception {
        JsonNode posted = post("PZ", line(null, null, 7, "1.23", "B-14"), status().isOk());
        Map<String, Object> stored = storedLine(posted);
        assertThat(stored.get("entered_price")).isNull();
        assertThat((BigDecimal) stored.get("value")).isEqualByComparingTo("8.61");
        assertThat(batchUnitCost("B-14")).isEqualByComparingTo("1.2300");
        JsonNode view = posted.get("lines").get(0);
        assertThat(view.has("enteredPrice")).isFalse();
        assertThat(view.has("enteredUnit")).isFalse();
    }

    @Test
    void pdfOfBaseOnlyLineIsUnchangedAndEnteredLineShowsEnteredPrice() throws Exception {
        JsonNode base = post("PZ", line(null, null, 5, "2.00", "B-15"), status().isOk());
        JsonNode cartons = post("PZ", line(null, "karton", 1, "10.00", "B-16"), status().isOk());
        String baseText = pdfText(base.get("id").asString());
        assertThat(baseText).contains("B-15").contains("5").contains("szt.").contains("2.00");
        assertThat(baseText).doesNotContain("karton");
        String cartonText = pdfText(cartons.get("id").asString());
        assertThat(cartonText).contains("1 karton").contains("10.00");
    }

    String pdfText(String id) throws Exception {
        byte[] pdf = mvc.perform(as(get("/api/v1/inventory/documents/{id}/pdf", id), company, ROLES, "")
                        .accept(org.springframework.http.MediaType.APPLICATION_PDF))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        PdfReader reader = new PdfReader(pdf);
        try {
            return new PdfTextExtractor(reader).getTextFromPage(1);
        } finally {
            reader.close();
        }
    }

    // ------------------------------------------------------------------ issues

    @Test
    void rwInCartonsIssuesBaseQuantity() throws Exception {
        post("PZ", line(null, "karton", 3, "24.00", "B-20"), status().isOk());
        JsonNode rw = postDoc("RW", List.of(line(null, "karton", 1, "0", "B-20")), List.of(), Map.of("reason", "DAMAGE"),
                status().isOk());
        assertThat(onHand()).isEqualTo(24);
        assertThat(storedLine(rw).get("quantity")).isEqualTo(12);
        assertThat(storedLine(rw).get("entered_unit")).isEqualTo("karton");
        assertThat(storedLine(rw).get("entered_price")).isNull();
    }

    @Test
    void mmInCartonsMovesBaseQuantity() throws Exception {
        post("PZ", line(null, "karton", 3, "24.00", "B-21"), status().isOk());
        String other = "EV" + company.toString().substring(0, 6).toUpperCase();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?, ?, ?, 'Drugi')",
                UUID.randomUUID(), company, other);
        JsonNode mm = postDoc("MM", List.of(line(null, "karton", 2, "0", "B-21")), List.of(),
                Map.of("targetWarehouseCode", other), status().isOk());
        assertThat(storedLine(mm).get("quantity")).isEqualTo(24);
        assertThat(jdbc.queryForObject("""
                SELECT COALESCE(SUM(b.on_hand), 0) FROM batches b JOIN warehouses w ON w.id = b.warehouse_id
                WHERE b.offer_id = ? AND w.code = ?""", Integer.class, product, other)).isEqualTo(24);
        assertThat(onHand()).isEqualTo(36);
    }

    @Test
    void issueAboveAvailabilityInCartonsIsRefused() throws Exception {
        post("PZ", line(null, "karton", 1, "24.00", "B-22"), status().isOk());
        JsonNode err = post("WZ", line(null, "karton", 2, "0", "B-22"), status().isUnprocessableContent());
        assertThat(err.get("code").asString()).isEqualTo("DOCUMENT_INVALID");
        assertThat(onHand()).isEqualTo(12);
    }

    // ------------------------------------------------------------------ PZK

    @Test
    void pzkCopiesEnteredFieldsAndCorrectsByExactlyOneCartonPrice() throws Exception {
        JsonNode pz = post("PZ", line(null, "karton", 1, "10.00", "B-30"), status().isOk());
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("refDocNo", pz.get("number").asString());
        extra.put("correction", Map.of("costKind", "TRANSPORT", "amount", "-10.00", "key", "value"));
        JsonNode pzk = postDoc("PZK", List.of(), List.of(), extra, status().isOk());
        Map<String, Object> stored = storedLine(pzk);
        assertThat(stored.get("entered_quantity")).isEqualTo(1);
        assertThat(stored.get("entered_unit")).isEqualTo("karton");
        assertThat((BigDecimal) stored.get("entered_price")).isEqualByComparingTo("10.00");
        assertThat((BigDecimal) stored.get("value")).isEqualByComparingTo("-10.00");
        assertThat(pzk.get("value").asString()).isEqualTo("-10.00");
        assertThat(batchUnitCost("B-30")).isEqualByComparingTo("0.0000");
    }

    @Test
    void draftTotalIsQuantityTimesEnteredPriceAndEqualsThePostedValue() throws Exception {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("type", "PZ");
        d.put("warehouseCode", wh);
        d.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        d.put("lines", List.of(line(null, "karton", 1, "10.00", "B-40")));
        d.put("costs", List.of());
        d.put("supplierName", "Dostawca");
        JsonNode draft = call(as(put("/api/v1/inventory/documents/drafts"), company, ROLES, "")
                .content(JsonText.write(d)), status().isOk());
        assertThat(draft.get("value").asString()).isEqualTo("10.00");
        assertThat(draft.get("lines").get(0).has("enteredUnit")).isFalse();
        d.put("id", draft.get("id").asString());
        JsonNode posted = call(as(post("/api/v1/inventory/documents"), company, ROLES, "").content(JsonText.write(d)),
                status().isOk());
        assertThat(posted.get("value").asString()).isEqualTo("10.00");
    }
}
