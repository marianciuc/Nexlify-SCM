package com.marianciuc.nexifly.inventory.imports;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

/** {@code GET /catalog/offers/by-external/{sku}}: integration resolves ERP Indeks → offerId (note 24 §5.3). */
class OfferByExternalIT extends IntegrationTestBase {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName("SKU of the acting seller → offer ref (case-insensitive); other seller / archived / unknown → 404; roles")
    void lookup() throws Exception {
        UUID seller = UUID.randomUUID();
        UUID offer = UUID.randomUUID();
        UUID archived = UUID.randomUUID();
        String sku = "BX-" + offer.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit_cost, tiers)
                VALUES (?, ?, ?, ?, 'ACTIVE', 14.00, 10.00, '[{"minQty":1,"unitPrice":14.00}]')""",
                offer, PriceImportIT.FOIL_MASTER, seller, sku);
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit_cost, tiers)
                VALUES (?, ?, ?, ?, 'ARCHIVED', 14.00, 10.00, '[{"minQty":1,"unitPrice":14.00}]')""",
                archived, PriceImportIT.FOIL_MASTER, seller, sku + "-OLD");

        mvc.perform(PriceImportIT.system(get("/api/v1/catalog/offers/by-external/{sku}", sku.toLowerCase()), seller))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(offer.toString()))
                .andExpect(jsonPath("$.sellerId").value(seller.toString()))
                .andExpect(jsonPath("$.sku").value(sku))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.price").value("14.00"))
                .andExpect(jsonPath("$.gtin").value(PriceImportIT.FOIL_GTIN));
        mvc.perform(PriceImportIT.system(get("/api/v1/catalog/offers/by-external/{sku}", sku), UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OFFER_UNKNOWN"));
        mvc.perform(PriceImportIT.system(get("/api/v1/catalog/offers/by-external/{sku}", sku + "-OLD"), seller))
                .andExpect(status().isNotFound());
        mvc.perform(seller(get("/api/v1/catalog/offers/by-external/{sku}", sku))).andExpect(status().isForbidden());
    }
}
