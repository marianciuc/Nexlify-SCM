package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.marianciuc.nexifly.billing.ksef.KsefSettingsService;
import com.marianciuc.nexifly.commons.error.DomainException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

/** The KSeF settings on a deployment with {@code billing.ksef.mode=off} and no master key (the default). */
@TestPropertySource(properties = {"billing.ksef.mode=off", "billing.ksef.master-key="})
class KsefSettingsOffIT extends DirectInvoiceItBase {

    @Autowired KsefSettingsService service;

    @Test
    void enableWhileModeOffIs409() throws Exception {
        mvc.perform(as(get(BASE + "/ksef/settings"), seller, "COMPANY_ADMIN")).andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("off")).andExpect(jsonPath("$.enabled").value(false));

        mvc.perform(as(put(BASE + "/ksef/settings"), seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true,\"acknowledgeSharedEnvironment\":true}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KSEF_DISABLED"));
        // the switch off and the other fields stay available
        mvc.perform(as(put(BASE + "/ksef/settings"), seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false,\"sendWithoutNip\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sendWithoutNip").value(true));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ksef_settings WHERE company_id = ? AND enabled",
                Integer.class, seller)).isZero();
    }

    @Test
    void withoutAMasterKeyNothingIsEncryptedAndCredentialsFailClearly() {
        assertThatThrownBy(() -> service.credentials(seller)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo("KSEF_MASTER_KEY_MISSING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ksef_settings WHERE company_id = ?", Integer.class, seller))
                .isZero(); // no plaintext, no half-written row
    }

    @Test
    void connectionTestWhileOffIs409() throws Exception {
        mvc.perform(as(post(BASE + "/ksef/settings/test"), seller, "COMPANY_ADMIN"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KSEF_DISABLED"));
    }
}
