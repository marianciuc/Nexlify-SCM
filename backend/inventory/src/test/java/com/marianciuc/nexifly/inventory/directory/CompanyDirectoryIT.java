package com.marianciuc.nexifly.inventory.directory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class CompanyDirectoryIT extends IntegrationTestBase {

    @Autowired
    CompanyDirectoryListener listener;
    @Autowired
    JdbcTemplate jdbc;

    static String event(String type, UUID company, String caps, String extra) {
        return """
                {"eventId":"%s","eventType":"%s","payload":{"companyId":"%s","capabilities":[%s],"taxId":"1234567890"%s}}
                """.formatted(UUID.randomUUID(), type, company, caps, extra);
    }

    @Test
    void registeredVerifiedBlockedLifecycleKeepsSeedNames() throws Exception {
        UUID company = UUID.randomUUID();
        String registered = event("CompanyRegistered", company, "\"BUY\",\"SELL\"", ",\"name\":\"Nowa Firma sp. z o.o.\",\"city\":\"Łódź\"");
        listener.onMessage(registered);
        listener.onMessage(registered.replaceFirst("\"eventId\":\"[^\"]+\"", "\"eventId\":\"" + UUID.randomUUID() + "\""));
        assertThat(jdbc.queryForObject("SELECT name FROM seller_profiles WHERE company_id = ?", String.class, company))
                .isEqualTo("Nowa Firma sp. z o.o.");
        assertThat(jdbc.queryForObject("SELECT name FROM pricing_buyers WHERE company_id = ?", String.class, company))
                .isEqualTo("Nowa Firma sp. z o.o.");
        listener.onMessage(event("CompanyVerified", company, "\"SELL\"", ""));
        assertThat(jdbc.queryForObject("SELECT verified FROM seller_profiles WHERE company_id = ?", Boolean.class, company)).isTrue();
        // event without a name keeps the existing (seeded) name
        listener.onMessage(event("CompanyVerified", AGRO, "\"SELL\"", ""));
        assertThat(jdbc.queryForObject("SELECT name FROM seller_profiles WHERE company_id = ?", String.class, AGRO))
                .isEqualTo("Agro-Pol sp. z o.o.");
    }

    @Test
    void blockedSellerDisappearsFromBuyerCatalog() throws Exception {
        UUID mega = MEGA;
        listener.onMessage(event("CompanyBlocked", mega, "\"BUY\",\"SELL\"", ",\"reason\":\"FRAUD\""));
        mvc.perform(buyer(get("/api/v1/catalog/master-products/20000000-0000-0000-0000-000000000004")))
                .andExpect(jsonPath("$.offers").isEmpty());
        listener.onMessage(event("CompanyUnblocked", mega, "\"BUY\",\"SELL\"", ""));
        mvc.perform(buyer(get("/api/v1/catalog/master-products/20000000-0000-0000-0000-000000000004")))
                .andExpect(jsonPath("$.offers[0].seller.id").value(mega.toString()));
    }
}
