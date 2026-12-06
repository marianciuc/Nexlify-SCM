package com.marianciuc.nexifly.inventory.label;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.marianciuc.nexifly.inventory.location.LocationItBase;

/** Labels on the real schema; every test runs in its own company and warehouse. */
class LabelApiIT extends LocationItBase {

    private static final String PRODUCTS = "/api/v1/inventory/labels/products";
    private static final String LOCATIONS = "/api/v1/inventory/labels/locations";
    private static final String BATCHES = "/api/v1/inventory/labels/batches";

    byte[] pdf(MockHttpServletRequestBuilder request) throws Exception {
        var res = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(res.getContentType()).startsWith("application/pdf");
        byte[] body = res.getContentAsByteArray();
        assertThat(new String(body, 0, 4, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF");
        return body;
    }

    static int pages(byte[] pdf) throws Exception {
        return new PdfReader(pdf).getNumberOfPages();
    }

    static String text(byte[] pdf) throws Exception {
        return new PdfTextExtractor(new PdfReader(pdf)).getTextFromPage(1);
    }

    String products(String format, UUID product, int copies) {
        return "{\"format\":\"%s\",\"items\":[{\"productId\":\"%s\",\"copies\":%d}]}".formatted(format, product, copies);
    }

    UUID anyLocation() throws Exception {
        return UUID.fromString(locations().get(0).get("id").asString());
    }

    @Test
    void productWithoutGtinUsesSku() throws Exception {
        newCompany(true);
        UUID p = product("SKU-BEZ-GTIN");
        byte[] pdf = pdf(owner(post(PRODUCTS)).content(products("A4_3X7", p, 2)));
        assertThat(pages(pdf)).isEqualTo(1);
        // product name, SKU line and the Code 128 caption (the SKU again, ASCII folded)
        assertThat(text(pdf)).contains("Produkt SKU-BEZ-GTIN").contains("SKU: SKU-BEZ-GTIN");
        assertThat(text(pdf).split("SKU-BEZ-GTIN", -1).length - 1).isGreaterThanOrEqualTo(6);
    }

    @Test
    void byDocumentPerUnitCountsQuantities() throws Exception {
        newCompany(true);
        UUID p = product("SKU-PZ");
        receive(p, "B1", 5, null);
        String doc = jdbc.queryForObject("SELECT id::text FROM stock_documents WHERE owner_company_id = ? AND type = 'PZ'",
                String.class, company);
        byte[] unit = pdf(owner(post(PRODUCTS)).content(
                "{\"format\":\"SINGLE_60X40\",\"documentId\":\"%s\",\"per\":\"UNIT\"}".formatted(doc)));
        assertThat(pages(unit)).isEqualTo(5);
        byte[] line = pdf(owner(post(PRODUCTS)).content(
                "{\"format\":\"SINGLE_60X40\",\"documentId\":\"%s\",\"per\":\"LINE\"}".formatted(doc)));
        assertThat(pages(line)).isEqualTo(1);
        assertThat(pages(pdf(owner(post(PRODUCTS)).content(
                "{\"format\":\"SINGLE_60X40\",\"documentId\":\"%s\"}".formatted(doc))))).isEqualTo(1);
        mvc.perform(owner(post(PRODUCTS)).content(
                "{\"format\":\"A4_3X7\",\"documentId\":\"%s\",\"per\":\"BOX\"}".formatted(doc)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(owner(post(PRODUCTS)).content(
                "{\"format\":\"A4_3X7\",\"documentId\":\"%s\"}".formatted(UUID.randomUUID())))
                .andExpect(status().isNotFound());
        mvc.perform(of(UUID.randomUUID(), post(PRODUCTS)).content(
                "{\"format\":\"A4_3X7\",\"documentId\":\"%s\"}".formatted(doc))).andExpect(status().isNotFound());
        // not a PZ
        jdbc.update("UPDATE stock_documents SET type = 'WZ' WHERE id = ?::uuid", doc);
        mvc.perform(owner(post(PRODUCTS)).content("{\"format\":\"A4_3X7\",\"documentId\":\"%s\"}".formatted(doc)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void over2000IsRejected() throws Exception {
        newCompany(true);
        UUID p = product("SKU-MANY");
        mvc.perform(owner(post(PRODUCTS)).content(products("A4_3X7", p, 2001)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(owner(post(PRODUCTS)).content("{\"format\":\"A4_3X7\",\"items\":[{\"productId\":\"%s\",\"copies\":1000},{\"productId\":\"%s\",\"copies\":1001}]}"
                .formatted(p, p))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(pages(pdf(owner(post(PRODUCTS)).content(products("A4_3X7", p, 2000))))).isEqualTo(96);
    }

    @Test
    void invalidRequestsAreRejected() throws Exception {
        newCompany(true);
        UUID p = product("SKU-BAD");
        mvc.perform(owner(post(PRODUCTS)).content(products("A4_3X7", p, 0)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(owner(post(PRODUCTS)).content(products("A5", p, 1)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(owner(post(PRODUCTS)).content("{\"format\":\"A4_3X7\",\"items\":[]}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(owner(post(LOCATIONS)).content("{\"format\":\"A4_3X7\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(owner(post(BATCHES)).content("{\"items\":[{\"batchId\":\"%s\"}]}".formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void locationAndBatchLabels() throws Exception {
        newCompany(true);
        UUID p = product("SKU-LB");
        UUID batch = receive(p, "LOT-9", 3, null);
        UUID loc = anyLocation();
        byte[] l = pdf(owner(post(LOCATIONS)).content(
                "{\"format\":\"SINGLE_60X40\",\"items\":[{\"locationId\":\"%s\",\"copies\":2}]}".formatted(loc)));
        assertThat(pages(l)).isEqualTo(2);
        assertThat(text(l)).contains("Magazyn: " + whCode);
        byte[] b = pdf(owner(post(BATCHES)).content(
                "{\"format\":\"A4_3X7\",\"items\":[{\"batchId\":\"%s\"}]}".formatted(batch)));
        assertThat(text(b)).contains("Partia LOT-9").contains("Produkt SKU-LB");
    }

    @Test
    void foreignIdsAre404() throws Exception {
        newCompany(true);
        UUID p = product("SKU-OWN");
        UUID batch = receive(p, "LOT-1", 3, null);
        UUID loc = anyLocation();
        UUID other = UUID.randomUUID();
        mvc.perform(of(other, post(PRODUCTS)).content(products("A4_3X7", p, 1)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        mvc.perform(of(other, post(LOCATIONS)).content(
                "{\"format\":\"A4_3X7\",\"items\":[{\"locationId\":\"%s\"}]}".formatted(loc)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("LOCATION_NOT_FOUND"));
        mvc.perform(of(other, post(BATCHES)).content(
                "{\"format\":\"A4_3X7\",\"items\":[{\"batchId\":\"%s\"}]}".formatted(batch)))
                .andExpect(status().isNotFound());
        mvc.perform(owner(post(LOCATIONS)).content(
                "{\"format\":\"A4_3X7\",\"items\":[{\"locationId\":\"%s\"}]}".formatted(UUID.randomUUID())))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("LOCATION_NOT_FOUND"));
        mvc.perform(owner(post(PRODUCTS)).content(products("A4_3X7", UUID.randomUUID(), 1)))
                .andExpect(status().isNotFound());
    }

    @Test
    void operatorMayPrint() throws Exception {
        newCompany(true);
        UUID p = product("SKU-OP");
        pdf(as(post(PRODUCTS), company, "WAREHOUSE_OPERATOR", "").content(products("A4_3X7", p, 1)));
        // the sales manager reads products now (I5) and may print them; roles outside the warehouse side may not
        pdf(as(post(PRODUCTS), company, "SALES_MANAGER", "").content(products("A4_3X7", p, 1)));
        mvc.perform(as(post(PRODUCTS), company, "PURCHASER", "").content(products("A4_3X7", p, 1)))
                .andExpect(status().isForbidden());
    }

    @Test
    void nullElementBlankAndMalformedIdsAre400() throws Exception {
        newCompany(true);
        for (String url : new String[] {PRODUCTS, LOCATIONS, BATCHES}) {
            mvc.perform(owner(post(url)).content("{\"format\":\"A4_3X7\",\"items\":[null]}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
            mvc.perform(owner(post(url)).content("{\"format\":\"A4_3X7\",\"items\":[{}]}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
            mvc.perform(owner(post(url)).content(
                    "{\"format\":\"A4_3X7\",\"items\":[{\"productId\":\" \",\"locationId\":\"\",\"batchId\":\" \"}]}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
            mvc.perform(owner(post(url)).content(
                    "{\"format\":\"A4_3X7\",\"items\":[{\"productId\":\"nope\",\"locationId\":\"nope\",\"batchId\":\"nope\"}]}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }

    @Test
    void draftOrCancelledPzIsRejected() throws Exception {
        newCompany(true);
        UUID p = product("SKU-DRAFT");
        receive(p, "B1", 2, null);
        String doc = jdbc.queryForObject("SELECT id::text FROM stock_documents WHERE owner_company_id = ? AND type = 'PZ'",
                String.class, company);
        String body = "{\"format\":\"A4_3X7\",\"documentId\":\"%s\"}".formatted(doc);
        for (String st : new String[] {"DRAFT", "CANCELLED"}) {
            jdbc.update("UPDATE stock_documents SET status = ? WHERE id = ?::uuid", st, doc);
            mvc.perform(owner(post(PRODUCTS)).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        jdbc.update("UPDATE stock_documents SET status = 'POSTED' WHERE id = ?::uuid", doc);
        pdf(owner(post(PRODUCTS)).content(body));
    }

    @Test
    void wrongCheckDigitGtinStillGetsALabel() throws Exception {
        newCompany(true);
        UUID p = product("SKU-GTIN");
        jdbc.update("UPDATE products SET gtin = '5901234123458' WHERE id = ?", p);
        byte[] pdf = pdf(owner(post(PRODUCTS)).content(products("SINGLE_60X40", p, 1)));
        assertThat(text(pdf)).contains("5901234123458");
    }

    @Test
    void onlyRolesWithProductReadMayPrintLocationsAndBatches() throws Exception {
        newCompany(true);
        UUID batch = receive(product("SKU-ROLE"), "LOT-R", 1, null);
        String loc = "{\"format\":\"A4_3X7\",\"items\":[{\"locationId\":\"%s\"}]}".formatted(anyLocation());
        String bat = "{\"format\":\"A4_3X7\",\"items\":[{\"batchId\":\"%s\"}]}".formatted(batch);
        pdf(as(post(LOCATIONS), company, "WAREHOUSE_OPERATOR", "").content(loc));
        pdf(as(post(BATCHES), company, "WAREHOUSE_OPERATOR", "").content(bat));
        mvc.perform(as(post(LOCATIONS), company, "PURCHASER", "").content(loc)).andExpect(status().isForbidden());
        mvc.perform(as(post(BATCHES), company, "PURCHASER", "").content(bat)).andExpect(status().isForbidden());
    }

    private UUID zoneOf(String code, String name) throws Exception {
        return UUID.fromString(call(owner(post("/api/v1/inventory/warehouses/" + whId + "/zones")).content(
                "{\"code\":\"%s\",\"name\":\"%s\",\"kind\":\"STORAGE\"}".formatted(code, name)),
                status().isCreated()).get("id").asString());
    }

    private String locationLabelText(UUID zoneId, String code) throws Exception {
        UUID loc = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouse_locations (id, warehouse_id, zone_id, code) VALUES (?, ?, ?, ?)", loc, whId,
                zoneId, code);
        return text(pdf(owner(post(LOCATIONS)).content(
                "{\"format\":\"SINGLE_60X40\",\"items\":[{\"locationId\":\"%s\"}]}".formatted(loc))));
    }

    @Test
    void zonePrintsOnceWhenItsCodeEqualsItsName() throws Exception {
        newCompany(true);
        UUID zone = zoneOf("X1", "X1");
        String text = locationLabelText(zone, "Z-1");
        assertThat(text).contains("Strefa: X1").doesNotContain("X1 X1");
    }

    @Test
    void zoneWithADifferentNameKeepsBoth() throws Exception {
        newCompany(true);
        UUID zone = zoneOf("X1", "Regały");
        assertThat(locationLabelText(zone, "Z-2")).contains("X1 Regały");
    }

    @Test
    void nullBodyIs400OnAllThreeEndpoints() throws Exception {
        newCompany(true);
        for (String url : new String[] {PRODUCTS, LOCATIONS, BATCHES}) {
            mvc.perform(owner(post(url)).content("null"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }
}
