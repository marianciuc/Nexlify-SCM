package com.marianciuc.nexifly.inventory.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

/** Units dictionary and the additional units of a product, on the real schema. */
class UnitApiIT extends IntegrationTestBase {

    static final String ROLES = "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR";
    static final String GTIN = "5901234123457";

    @Autowired
    JdbcTemplate jdbc;

    UUID company;
    UUID product;

    @BeforeEach
    void freshProduct() {
        company = UUID.randomUUID();
        product = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, company_id, sku, name, created_at, updated_at) VALUES (?, ?, 'U-1', 'Taśma', now(), now())",
                product, company);
    }

    MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder b) {
        return as(b, company, ROLES, "");
    }

    String url() {
        return "/api/v1/inventory/products/" + product + "/units";
    }

    @Test
    void dictionaryListsTheElevenUnits() throws Exception {
        mvc.perform(admin(get("/api/v1/inventory/units")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(11))
                .andExpect(jsonPath("$[?(@.code=='m2')].label").value("m²"));
    }

    @Test
    void putUnitsReplacesList() throws Exception {
        mvc.perform(admin(put(url())).content("[{\"unitCode\":\"karton\",\"factor\":12,\"gtin\":\"" + GTIN + "\"},"
                        + "{\"unitCode\":\"paleta\",\"factor\":480}]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].unitCode").value("karton"))
                .andExpect(jsonPath("$[0].gtin").value(GTIN));
        mvc.perform(admin(put(url())).content("[{\"unitCode\":\"opak\",\"factor\":6}]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(admin(get(url())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].unitCode").value("opak"))
                .andExpect(jsonPath("$[0].label").value("opak."))
                .andExpect(jsonPath("$[0].factor").value(6));
        mvc.perform(admin(put(url())).content("[]")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_units WHERE product_id = ?", Integer.class, product))
                .isZero();
    }

    @Test
    void baseUnitAsAdditionalIs422() throws Exception {
        mvc.perform(admin(put(url())).content("[{\"unitCode\":\"szt\",\"factor\":12}]"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("UNIT_CONVERSION_INVALID"));
    }

    @Test
    void factorOneIs422() throws Exception {
        mvc.perform(admin(put(url())).content("[{\"unitCode\":\"karton\",\"factor\":1}]"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("UNIT_CONVERSION_INVALID"));
        mvc.perform(admin(put(url())).content("[{\"unitCode\":\"karton\"}]"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("UNIT_CONVERSION_INVALID"));
    }

    @Test
    void unknownUnitCodeIs422() throws Exception {
        mvc.perform(admin(put(url())).content("[{\"unitCode\":\"rolka\",\"factor\":4}]"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("UNIT_CONVERSION_INVALID"));
    }

    @Test
    void duplicatedUnitIs422() throws Exception {
        mvc.perform(admin(put(url())).content("[{\"unitCode\":\"karton\",\"factor\":4},{\"unitCode\":\"karton\",\"factor\":5}]"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("UNIT_CONVERSION_INVALID"));
    }

    @Test
    void unitGtinMustBeValid() throws Exception {
        mvc.perform(admin(put(url())).content("[{\"unitCode\":\"karton\",\"factor\":12,\"gtin\":\"5901234123450\"}]"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("GTIN_INVALID"));
    }

    @Test
    void foreignProductIs404() throws Exception {
        MockHttpServletRequestBuilder other = as(put(url()), UUID.randomUUID(), ROLES, "");
        mvc.perform(other.content("[]")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        mvc.perform(as(get(url()), UUID.randomUUID(), ROLES, "")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    void writingNeedsProductWriteRole() throws Exception {
        mvc.perform(as(put(url()), company, "WAREHOUSE_OPERATOR", "").content("[]"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get(url()), company, "WAREHOUSE_OPERATOR", "")).andExpect(status().isOk());
    }

    @Test
    void unitGtinUsedByAnotherProductOrUnitIs409() throws Exception {
        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, company_id, sku, name, gtin, created_at, updated_at) VALUES (?, ?, 'U-2', 'Inny', ?, now(), now())",
                other, company, GTIN);
        mvc.perform(admin(put(url())).content("[{\"unitCode\":\"karton\",\"factor\":12,\"gtin\":\"" + GTIN + "\"}]"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_GTIN_EXISTS"));
        jdbc.update("UPDATE products SET gtin = NULL WHERE id = ?", other);
        jdbc.update("INSERT INTO product_units (product_id, unit_code, factor, gtin) VALUES (?, 'opak', 6, ?)", other, GTIN);
        mvc.perform(admin(put(url())).content("[{\"unitCode\":\"karton\",\"factor\":12,\"gtin\":\"" + GTIN + "\"}]"))
                .andExpect(status().isConflict());
        mvc.perform(admin(put("/api/v1/inventory/products/" + other + "/units"))
                        .content("[{\"unitCode\":\"opak\",\"factor\":6,\"gtin\":\"" + GTIN + "\"}]"))
                .andExpect(status().isOk());
    }

    @Test
    void baseUnitCannotBecomeAnAdditionalUnit() throws Exception {
        mvc.perform(admin(put(url())).content("[{\"unitCode\":\"karton\",\"factor\":12}]")).andExpect(status().isOk());
        mvc.perform(admin(put("/api/v1/inventory/products/" + product))
                        .content("{\"sku\":\"U-1\",\"name\":\"Taśma\",\"baseUnit\":\"karton\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("UNIT_CONVERSION_INVALID"));
        mvc.perform(admin(put("/api/v1/inventory/products/" + product))
                        .content("{\"sku\":\"U-1\",\"name\":\"Taśma\",\"baseUnit\":\"kg\"}"))
                .andExpect(status().isOk());
    }
}
