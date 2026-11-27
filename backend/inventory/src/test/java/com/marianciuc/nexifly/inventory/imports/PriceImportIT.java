package com.marianciuc.nexifly.inventory.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;

/**
 * Integration-service price import (ERP PRICE / EDIFACT PRICAT) and GTIN → offer lookup (EDIFACT LIN/PIA):
 * {@code PUT /catalog/offers/by-external/{sku}/price}, {@code GET /catalog/offers/by-gtin/{gtin}?sellerId=}.
 * A fresh seller per test; system identity + X-Acting-Company-Id as in {@link ImportIT}.
 */
class PriceImportIT extends IntegrationTestBase {

    static final UUID FOIL_MASTER = UUID.fromString("20000000-0000-0000-0000-000000000012");
    static final String FOIL_GTIN = "5901234123440";

    @Autowired
    JdbcTemplate jdbc;

    UUID seller;
    UUID offer;
    String sku;

    static MockHttpServletRequestBuilder system(MockHttpServletRequestBuilder b, UUID acting) {
        MockHttpServletRequestBuilder r = b.header("Authorization", TestJwts.system())
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON);
        return acting == null ? r : r.header("X-Acting-Company-Id", acting.toString());
    }

    @BeforeEach
    void freshSeller() {
        seller = UUID.randomUUID();
        offer = UUID.randomUUID();
        sku = "PR-" + offer.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit_cost, tiers)
                VALUES (?, ?, ?, ?, 'ACTIVE', 14.00, 10.00, '[{"minQty":1,"unitPrice":14.00}]')""",
                offer, FOIL_MASTER, seller, sku);
    }

    @Test
    @DisplayName("Price import updates price + MOQ of the acting seller's offer (SKU case-insensitive) and publishes OfferUpserted")
    void priceImport() throws Exception {
        mvc.perform(system(put("/api/v1/catalog/offers/by-external/{sku}/price", sku.toLowerCase()), seller)
                        .content("{\"price\":\"15,50\",\"currency\":\"pln\",\"moq\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("UPDATED"))
                .andExpect(jsonPath("$.offerId").value(offer.toString()));
        Map<String, Object> row = jdbc.queryForMap("SELECT net_price, moq, price_source FROM offers WHERE id = ?", offer);
        assertThat((BigDecimal) row.get("net_price")).isEqualByComparingTo("15.50");
        assertThat(row).containsEntry("moq", 5).containsEntry("price_source", "MANUAL");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'OfferUpserted'",
                Long.class, offer)).isEqualTo(1);
        // without currency / moq
        mvc.perform(system(put("/api/v1/catalog/offers/by-external/{sku}/price", sku), seller).content("{\"price\":\"16\"}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT moq FROM offers WHERE id = ?", Integer.class, offer)).isEqualTo(5);
    }

    @Test
    @DisplayName("Unknown / foreign / archived SKU → 404 OFFER_UNKNOWN; malformed body → 400; low margin → 422; roles")
    void priceImportErrors() throws Exception {
        mvc.perform(system(put("/api/v1/catalog/offers/by-external/{sku}/price", "NOPE-1"), seller).content("{\"price\":\"15\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OFFER_UNKNOWN"));
        mvc.perform(system(put("/api/v1/catalog/offers/by-external/{sku}/price", sku), AGRO).content("{\"price\":\"15\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OFFER_UNKNOWN"));
        for (String bad : new String[]{"{}", "{\"price\":\"abc\"}", "{\"price\":\"-1\"}", "{\"price\":\"0\"}",
                "{\"price\":\"15\",\"currency\":\"EUR\"}", "{\"price\":\"15\",\"moq\":0}"}) {
            mvc.perform(system(put("/api/v1/catalog/offers/by-external/{sku}/price", sku), seller).content(bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(system(put("/api/v1/catalog/offers/by-external/{sku}/price", sku), seller).content("{\"price\":\"10.20\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MARGIN_BELOW_MIN"));
        mvc.perform(as(put("/api/v1/catalog/offers/by-external/{sku}/price", sku), seller, "SALES_MANAGER,COMPANY_ADMIN", "SELL")
                        .content("{\"price\":\"15\"}"))
                .andExpect(status().isForbidden());
        jdbc.update("UPDATE offers SET status = 'ARCHIVED' WHERE id = ?", offer);
        mvc.perform(system(put("/api/v1/catalog/offers/by-external/{sku}/price", sku), seller).content("{\"price\":\"15\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OFFER_UNKNOWN"));
    }

    @Test
    @DisplayName("GTIN lookup: offers of every seller or of one seller; archived hidden; 400 on malformed input")
    void byGtin() throws Exception {
        mvc.perform(system(get("/api/v1/catalog/offers/by-gtin/{gtin}", FOIL_GTIN), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id=='" + offer + "')].sku").value(sku))
                .andExpect(jsonPath("$[?(@.sku=='FS-20-500')].sellerId").value(AGRO.toString()));
        mvc.perform(system(get("/api/v1/catalog/offers/by-gtin/{gtin}", FOIL_GTIN).param("sellerId", seller.toString()), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(offer.toString()))
                .andExpect(jsonPath("$[0].sellerId").value(seller.toString()))
                .andExpect(jsonPath("$[0].price").value("14.00"))
                .andExpect(jsonPath("$[0].currency").value("PLN"))
                .andExpect(jsonPath("$[0].gtin").value(FOIL_GTIN));
        mvc.perform(system(get("/api/v1/catalog/offers/by-gtin/{gtin}", "00000000"), null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        jdbc.update("UPDATE offers SET status = 'ARCHIVED' WHERE id = ?", offer);
        mvc.perform(system(get("/api/v1/catalog/offers/by-gtin/{gtin}", FOIL_GTIN).param("sellerId", seller.toString()), null))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(system(get("/api/v1/catalog/offers/by-gtin/{gtin}", "12AB"), null)).andExpect(status().isBadRequest());
        mvc.perform(system(get("/api/v1/catalog/offers/by-gtin/{gtin}", FOIL_GTIN).param("sellerId", "x"), null))
                .andExpect(status().isBadRequest());
        mvc.perform(seller(get("/api/v1/catalog/offers/by-gtin/{gtin}", FOIL_GTIN))).andExpect(status().isForbidden());
    }
}
