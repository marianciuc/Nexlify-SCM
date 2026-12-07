package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;

import com.marianciuc.nexifly.billing.ksef.FakeKsefGateway;
import com.marianciuc.nexifly.billing.ksef.KsefGateway;
import com.marianciuc.nexifly.billing.ksef.TestNips;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** {@code POST /api/v1/billing/ksef/settings/test} with {@code billing.ksef.mode=fake} (WS-3 Task 11). */
@TestPropertySource(properties = {"billing.ksef.mode=fake", "billing.ksef.allow-fake=true"})
class KsefConnectionTestIT extends DirectInvoiceItBase {

    static final String MASTER_KEY = KsefSettingsIT.randomKey();

    @DynamicPropertySource
    static void masterKey(DynamicPropertyRegistry r) {
        r.add("billing.ksef.master-key", () -> MASTER_KEY);
    }

    @Autowired KsefGateway gateway;

    ResultActions check(String roles) throws Exception {
        return mvc.perform(as(post(BASE + "/ksef/settings/test"), seller, roles));
    }

    void enable() throws Exception {
        mvc.perform(as(put(BASE + "/ksef/settings"), seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true,\"acknowledgeSharedEnvironment\":true,\"contextNip\":\""
                        + TestNips.random() + "\"}")).andExpect(status().isOk());
    }

    Map<String, Object> stored() {
        return jdbc.queryForMap("SELECT * FROM ksef_settings WHERE company_id = ?", seller);
    }

    @Test
    void testConnectionIsOkWithFake() throws Exception {
        assertThat(gateway).isInstanceOf(FakeKsefGateway.class);
        enable();
        long version = ((Number) stored().get("version")).longValue();

        JsonNode result = body(check("COMPANY_ADMIN").andExpect(status().isOk()));

        assertThat(result.propertyNames()).containsExactlyInAnyOrder("ok", "code", "message", "checkedAt");
        assertThat(result.get("ok").asBoolean()).isTrue();
        assertThat(result.get("code").asString()).isEqualTo("OK");
        assertThat(result.get("message").asString()).isNotBlank();
        Instant checkedAt = Instant.parse(result.get("checkedAt").asString());
        Map<String, Object> row = stored();
        assertThat(row.get("last_check_ok")).isEqualTo(true);
        assertThat(row.get("last_check_message")).isEqualTo(result.get("message").asString());
        assertThat(((java.sql.Timestamp) row.get("last_check_at")).toInstant()).isEqualTo(checkedAt);
        // a targeted update: the settings version is untouched, so a concurrent settings change is not refused
        assertThat(((Number) row.get("version")).longValue()).isEqualTo(version);

        // the result shows in the settings, and a settings change afterwards keeps it
        mvc.perform(as(put(BASE + "/ksef/settings"), seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sendWithoutNip\":true,\"version\":" + version + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lastCheckOk").value(true))
                .andExpect(jsonPath("$.lastCheckAt").value(checkedAt.toString()));
        assertThat(stored().get("last_check_ok")).isEqualTo(true);
    }

    @Test
    void notEnabledIs409() throws Exception {
        check("COMPANY_ADMIN").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KSEF_NOT_ENABLED"));

        enable();
        mvc.perform(as(put(BASE + "/ksef/settings"), seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}")).andExpect(status().isOk());
        check("COMPANY_ADMIN").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KSEF_NOT_ENABLED"));
        assertThat(stored().get("last_check_at")).isNull();
    }

    @Test
    void onlyTheCompanyAdminMayRunTheCheck() throws Exception {
        enable();
        check("COMPANY_FINANCE").andExpect(status().isForbidden());
        check("SALES_MANAGER").andExpect(status().isForbidden());
        assertThat(stored().get("last_check_at")).isNull();
    }
}
