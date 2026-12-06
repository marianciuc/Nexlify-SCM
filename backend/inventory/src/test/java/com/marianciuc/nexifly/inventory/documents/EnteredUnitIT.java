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
                SELECT quantity, price, unit_cost, entered_quantity, entered_unit, unit, value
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
}
