package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.InvoiceSettings;
import com.marianciuc.nexifly.billing.direct.InvoiceSettingsRepository;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** Per-company invoice settings: default payment method and VAT-exemption basis (WS-3 Task 8). */
class InvoiceSettingsIT extends DirectInvoiceItBase {

    @MockitoSpyBean InvoiceSettingsRepository repository;

    ResultActions getSettings(String roles) throws Exception {
        return mvc.perform(as(get(BASE + "/invoice-settings"), seller, roles));
    }

    int settingsRows() {
        return jdbc.queryForObject("SELECT count(*) FROM invoice_settings WHERE company_id = ?", Integer.class, seller);
    }

    @Test
    void defaultsArePrzelewAndNoExemption() throws Exception {
        JsonNode v = body(getSettings("COMPANY_FINANCE").andExpect(status().isOk()));

        assertThat(v.get("defaultPaymentMethod").asString()).isEqualTo("PRZELEW");
        assertThat(v.get("exemptionBasisKind").isNull()).isTrue();
        assertThat(v.get("exemptionBasisText").isNull()).isTrue();
        assertThat(v.get("version").asLong()).isZero();
        assertThat(settingsRows()).isZero(); // a GET never writes
    }

    @Test
    void putStoresTrimmedAndBumpsVersion() throws Exception {
        JsonNode v = body(putSettings("KARTA", "ustawa", "  art. 43 ust. 1 pkt 2 ustawy o VAT ")
                .andExpect(status().isOk()));

        assertThat(v.get("defaultPaymentMethod").asString()).isEqualTo("KARTA");
        assertThat(v.get("exemptionBasisKind").asString()).isEqualTo("USTAWA");
        assertThat(v.get("exemptionBasisText").asString()).isEqualTo("art. 43 ust. 1 pkt 2 ustawy o VAT");
        assertThat(v.get("version").asLong()).isZero();
        assertThat(settingsRows()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT updated_by FROM invoice_settings WHERE company_id = ?", String.class,
                seller)).isEqualTo(USER.toString());

        JsonNode again = body(putSettings("GOTOWKA", null, null).andExpect(status().isOk()));
        assertThat(again.get("version").asLong()).isEqualTo(1);
        assertThat(again.get("exemptionBasisKind").isNull()).isTrue();
        assertThat(again.get("exemptionBasisText").isNull()).isTrue();
        JsonNode read = body(getSettings("SALES_MANAGER").andExpect(status().isOk()));
        assertThat(read.get("defaultPaymentMethod").asString()).isEqualTo("GOTOWKA");
        assertThat(read.get("version").asLong()).isEqualTo(1);
    }

    @Test
    void blankTextCountsAsAbsentAndMissingMethodIsPrzelew() throws Exception {
        JsonNode v = body(putSettings(null, null, "   ").andExpect(status().isOk()));
        assertThat(v.get("defaultPaymentMethod").asString()).isEqualTo("PRZELEW");
        assertThat(v.get("exemptionBasisText").isNull()).isTrue();

        putSettings("PRZELEW", "INNA", "  ").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_SETTINGS_INVALID"));
    }

    @Test
    void putExemptionNeedsKindAndText422() throws Exception {
        putSettings("PRZELEW", "USTAWA", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_SETTINGS_INVALID"));
        putSettings("PRZELEW", null, "art. 43").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_SETTINGS_INVALID"));
        putSettings("PRZELEW", "ROZPORZADZENIE", "art. 43").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_SETTINGS_INVALID"));
        putSettings("BLIK", null, null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_SETTINGS_INVALID"));
        putSettings("PRZELEW", "INNA", "x".repeat(257)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_SETTINGS_INVALID"));
        putSettings("PRZELEW", "INNA", "x".repeat(256)).andExpect(status().isOk());
        assertThat(settingsRows()).isEqualTo(1); // the refused ones wrote nothing
    }

    @Test
    void onlyAdminAndFinanceMayWrite403ForSalesManager() throws Exception {
        putSettings(seller, "SALES_MANAGER", "PRZELEW", null, null).andExpect(status().isForbidden());
        putSettings(seller, "WAREHOUSE_SUPERVISOR", "PRZELEW", null, null).andExpect(status().isForbidden());
        assertThat(settingsRows()).isZero();
        putSettings(seller, "COMPANY_FINANCE", "KARTA", null, null).andExpect(status().isOk());
        putSettings(seller, "COMPANY_ADMIN", "GOTOWKA", null, null).andExpect(status().isOk());

        getSettings("SALES_MANAGER").andExpect(status().isOk());
        getSettings("WAREHOUSE_SUPERVISOR").andExpect(status().isForbidden());
    }

    @Test
    void bankAccountAndSellerAreReadOnly() throws Exception {
        mvc.perform(as(put(BASE + "/invoice-settings"), seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"defaultPaymentMethod":"PRZELEW","bankAccount":"PL00000000000000000000000000",
                                 "seller":{"name":"Hacker sp. z o.o.","nip":"1111111111"}}"""))
                .andExpect(status().isOk());

        JsonNode v = body(getSettings("COMPANY_ADMIN").andExpect(status().isOk()));
        assertThat(v.get("bankAccount").asString()).isEqualTo("PL27114020040000300201355387");
        assertThat(v.get("seller").get("name").asString()).isEqualTo("Agro-Pol sp. z o.o.");
        assertThat(v.get("seller").get("nip").asString()).isEqualTo("7122903451");
        assertThat(jdbc.queryForObject("SELECT iban FROM company_profiles WHERE company_id = ?", String.class, seller))
                .isEqualTo("PL27114020040000300201355387");
    }

    @Test
    void staleVersionIs409() throws Exception {
        putSettings("PRZELEW", null, null).andExpect(status().isOk()); // version 0
        putSettings("KARTA", null, null).andExpect(status().isOk());   // version 1

        mvc.perform(as(put(BASE + "/invoice-settings"), seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"defaultPaymentMethod\":\"GOTOWKA\",\"version\":0}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONCURRENT_UPDATE"));
        mvc.perform(as(put(BASE + "/invoice-settings"), seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"defaultPaymentMethod\":\"GOTOWKA\",\"version\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        assertThat(jdbc.queryForObject("SELECT default_payment_method FROM invoice_settings WHERE company_id = ?",
                String.class, seller)).isEqualTo("GOTOWKA");
    }

    @Test
    void staleVersionOnAFirstWriteIs409() throws Exception {
        mvc.perform(as(put(BASE + "/invoice-settings"), seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"defaultPaymentMethod\":\"KARTA\",\"version\":3}"))
                .andExpect(status().isConflict());
        assertThat(settingsRows()).isZero();
    }

    @Test
    void settingsOfOneCompanyAreInvisibleToAnother() throws Exception {
        putSettings("KARTA", "USTAWA", "art. 43").andExpect(status().isOk());
        UUID other = UUID.randomUUID();
        companies.save(new com.marianciuc.nexifly.billing.company.CompanyProfile(other, "Inna sp. z o.o.", "5833012343",
                "ul. B 2", "PL61109010140000071219812874"));
        JsonNode v = body(mvc.perform(as(get(BASE + "/invoice-settings"), other, "COMPANY_ADMIN"))
                .andExpect(status().isOk()));
        assertThat(v.get("defaultPaymentMethod").asString()).isEqualTo("PRZELEW");
        assertThat(v.get("exemptionBasisKind").isNull()).isTrue();
        assertThat(v.get("seller").get("name").asString()).isEqualTo("Inna sp. z o.o.");
    }

    /** Two first writes: the loser sees no row, then loses the primary key race → 409, not 500. */
    @Test
    void concurrentFirstWriteIs409() throws Exception {
        // the winner's row is committed, but this request read before it: its findById saw nothing
        jdbc.update("INSERT INTO invoice_settings (company_id, default_payment_method) VALUES (?, 'GOTOWKA')", seller);
        org.mockito.Mockito.doReturn(java.util.Optional.empty()).when(repository).findById(seller);

        putSettings("KARTA", null, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_UPDATE"));
        assertThat(jdbc.queryForObject("SELECT default_payment_method FROM invoice_settings WHERE company_id = ?",
                String.class, seller)).isEqualTo("GOTOWKA");
    }
}
