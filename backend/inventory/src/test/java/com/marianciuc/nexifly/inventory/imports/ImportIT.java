package com.marianciuc.nexifly.inventory.imports;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Integration-service imports: system identity + X-Acting-Company-Id (honoured only for SYSTEM_INTERNAL). */
class ImportIT extends IntegrationTestBase {

    static final UUID SYSTEM_USER = UUID.fromString("00000000-0000-0000-0000-000000000000");

    static MockHttpServletRequestBuilder system(MockHttpServletRequestBuilder b, UUID acting) {
        return b.header("X-User-Id", SYSTEM_USER.toString())
                .header("X-User-Roles", "SYSTEM_INTERNAL")
                .header("X-Acting-Company-Id", acting.toString())
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON);
    }

    @Test
    void offerUpsertUpdatesExistingSkuOfActingSeller() throws Exception {
        mvc.perform(system(put("/api/v1/catalog/offers/by-external/{id}", "FS-20-500"), AGRO)
                        .content("{\"externalSku\":\"FS-20-500\",\"name\":\"Folia\",\"gtin\":\"5901234123440\",\"netPrice\":\"22.40\",\"moq\":40,\"source\":\"IMPORT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("UPDATED"))
                .andExpect(jsonPath("$.id").value("30000000-0000-0000-0000-000000000012"));
        mvc.perform(seller(get("/api/v1/seller/offers").param("size", "100")))
                .andExpect(jsonPath("$.content[?(@.sku=='FS-20-500')].netPrice").value("22.40"));
    }

    @Test
    void offerUpsertLinksToMasterByGtinAndBlocksLowMargin() throws Exception {
        String sku = "IMP-" + System.nanoTime();
        mvc.perform(system(put("/api/v1/catalog/offers/by-external/{id}", sku), MEGA)
                        .content("{\"externalSku\":\"" + sku + "\",\"name\":\"Rękawice L\",\"gtin\":\"5906660102243\",\"netPrice\":\"22.00\",\"moq\":10}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.outcome").value("LINKED"))
                .andExpect(jsonPath("$.offerId").isString());
        // CP-FL-5 costs 28.70 → 20.00 is below the 5 % margin
        mvc.perform(system(put("/api/v1/catalog/offers/by-external/{id}", "CP-FL-5"), AGRO)
                        .content("{\"externalSku\":\"CP-FL-5\",\"netPrice\":\"20.00\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MARGIN_BELOW_MIN"));
    }

    @Test
    void receiptImportCreatesPzDraftAndStockExportWorks() throws Exception {
        mvc.perform(system(post("/api/v1/inventory/documents"), AGRO)
                        .content("{\"type\":\"PZ\",\"externalRef\":\"WMS-77\",\"source\":\"IMPORT\",\"fields\":{\"ean\":\"5901234123457\",\"ilosc\":\"120\",\"magazyn\":\"SZC1\",\"partia\":\"IMP-77\"}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.outcome").value("CREATED"))
                .andExpect(jsonPath("$.documentId").isString());
        mvc.perform(system(get("/api/v1/inventory/stock-levels"), AGRO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].warehouseCode").isString());
    }

    @Test
    void actingHeaderIsIgnoredForNonSystemCallers() throws Exception {
        // a sales manager of Mega-Trade cannot act as Agro-Pol: tenant stays Mega-Trade, and the import role is missing
        mvc.perform(as(put("/api/v1/catalog/offers/by-external/{id}", "FS-20-500"), MEGA, "SALES_MANAGER,COMPANY_ADMIN", "SELL")
                        .header("X-Acting-Company-Id", AGRO.toString())
                        .content("{\"externalSku\":\"FS-20-500\",\"netPrice\":\"1.00\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/inventory/stock-levels"), MEGA, "WAREHOUSE_SUPERVISOR", "SELL")
                        .header("X-Acting-Company-Id", AGRO.toString()))
                .andExpect(jsonPath("$[?(@.warehouseCode=='SZC1')]").isEmpty());
    }
}
