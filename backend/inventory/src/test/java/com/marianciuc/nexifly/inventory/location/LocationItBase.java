package com.marianciuc.nexifly.inventory.location;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** Fresh warehouse-only company per test with its own warehouse, products and plan (shared seed stays untouched). */
public abstract class LocationItBase extends IntegrationTestBase {

    protected static final String ROLES = "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR";

    @Autowired
    protected JdbcTemplate jdbc;

    protected UUID company;
    protected String whCode;
    protected UUID whId;

    protected MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder b) {
        return as(b, company, ROLES, "");
    }

    protected MockHttpServletRequestBuilder of(UUID other, MockHttpServletRequestBuilder b) {
        return as(b, other, ROLES, "");
    }

    protected JsonNode call(MockHttpServletRequestBuilder request, ResultMatcher expected) throws Exception {
        String body = mvc.perform(request).andExpect(expected).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        return body.isBlank() ? null : JsonText.mapper().readTree(body);
    }

    /** Creates the company, its first warehouse and (optionally) the MAGAZYN_PRO plan with BIN_LOCATIONS. */
    protected void newCompany(boolean pro) throws Exception {
        company = UUID.randomUUID();
        if (pro) {
            plan(company, true);
        }
        whCode = "L" + company.toString().substring(0, 6).toUpperCase();
        whId = warehouse(company, whCode);
    }

    protected void plan(UUID forCompany, boolean pro) {
        jdbc.update("DELETE FROM company_entitlements WHERE company_id = ?", forCompany);
        jdbc.update("""
                INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                                  max_documents_per_month, version, updated_at)
                VALUES (?, ?, '', ?, ?, 10, ?, 1, now())""", forCompany, pro ? "MAGAZYN_PRO" : "START",
                pro ? "API,BIN_LOCATIONS,FORECAST" : "", pro ? null : 1, pro ? null : 50);
    }

    protected UUID warehouse(UUID owner, String code) throws Exception {
        JsonNode w = call(of(owner, post("/api/v1/warehouses"))
                .content("{\"code\":\"%s\",\"name\":\"Magazyn %s\",\"address\":\"ul. Testowa 1\",\"zones\":\"X1, X2\"}"
                        .formatted(code, code)), status().is2xxSuccessful());
        return UUID.fromString(w.get("id").asString());
    }

    protected UUID product(String sku) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO products (id, company_id, sku, name, created_at, updated_at)
                VALUES (?, ?, ?, ?, now(), now())""", id, company, sku, "Produkt " + sku);
        return id;
    }

    /** Posts a PZ of one line; {@code location} may be null. Returns the batch row id of the line. */
    protected UUID receive(UUID product, String batchNo, int qty, String location) throws Exception {
        return receive(whCode, product, batchNo, qty, location);
    }

    protected UUID receive(String warehouseCode, UUID product, String batchNo, int qty, String location)
            throws Exception {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("id", "l1");
        line.put("productId", product.toString());
        line.put("productName", "");
        line.put("batchNo", batchNo);
        line.put("quantity", qty);
        line.put("price", "2.00");
        if (location != null) {
            line.put("location", location);
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("type", "PZ");
        doc.put("warehouseCode", warehouseCode);
        doc.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        doc.put("lines", List.of(line));
        doc.put("costs", List.of());
        doc.put("supplierName", "Dostawca");
        doc.put("supplierDocNo", "FV 1");
        call(owner(post("/api/v1/inventory/documents")).content(JsonText.write(doc)), status().isOk());
        return batchId(product, batchNo);
    }

    protected UUID batchId(UUID product, String batchNo) {
        return jdbc.queryForObject("SELECT id FROM batches WHERE offer_id = ? AND batch_no = ?", UUID.class, product,
                batchNo);
    }

    protected JsonNode batch(UUID id) throws Exception {
        return call(owner(get("/api/v1/inventory/batches/{id}", id)), status().isOk());
    }

    protected JsonNode locations() throws Exception {
        return call(owner(get("/api/v1/inventory/warehouses/{id}/locations", whId)), status().isOk());
    }

    protected JsonNode zones() throws Exception {
        return call(owner(get("/api/v1/inventory/warehouses/{id}/zones", whId)), status().isOk());
    }

    protected static JsonNode byCode(JsonNode list, String code) {
        return StreamSupport.stream(list.spliterator(), false).filter(n -> n.get("code").asString().equals(code))
                .findFirst().orElseThrow(() -> new AssertionError("no " + code + " in " + list));
    }

    protected static boolean hasCode(JsonNode list, String code) {
        return StreamSupport.stream(list.spliterator(), false).anyMatch(n -> n.get("code").asString().equals(code));
    }
}
