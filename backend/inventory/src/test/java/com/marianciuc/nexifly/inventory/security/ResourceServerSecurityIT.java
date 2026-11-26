package com.marianciuc.nexifly.inventory.security;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/**
 * ADR-005 smoke against the real chain: identity only from a verified Keycloak JWT. No/forged/expired/wrong-issuer
 * token → 401, client-sent identity headers mean nothing, role mismatch → 403, foreign tenant → 404, and
 * {@code X-Acting-Company-Id} only for a verified {@code SYSTEM_INTERNAL} token.
 */
class ResourceServerSecurityIT extends IntegrationTestBase {

    static final String OFFERS = "/api/v1/seller/offers";
    static final String MEGA_OFFER = "30000000-0000-0000-0000-000000000003";

    @Test
    void missingOrInvalidTokenIs401() throws Exception {
        mvc.perform(get(OFFERS)).andExpect(status().isUnauthorized());
        mvc.perform(get(OFFERS).header("Authorization", TestJwts.builder().userId(USER).companyId(AGRO)
                .roles("SALES_MANAGER").capabilities("SELL").signedWithForeignKey().bearer()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(OFFERS).header("Authorization", TestJwts.builder().userId(USER).companyId(AGRO)
                .roles("SALES_MANAGER").capabilities("SELL").expired().bearer()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(OFFERS).header("Authorization", TestJwts.builder().userId(USER).companyId(AGRO)
                .roles("SALES_MANAGER").capabilities("SELL").issuer("http://evil.example/realms/nexlify").bearer()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(OFFERS).header("Authorization", "Bearer not-a-jwt")).andExpect(status().isUnauthorized());
    }

    @Test
    void clientIdentityHeadersAreIgnored() throws Exception {
        mvc.perform(get(OFFERS)
                        .header("X-User-Id", USER.toString())
                        .header("X-Tenant-Id", AGRO.toString())
                        .header("X-User-Roles", "SALES_MANAGER,COMPANY_ADMIN,SYSTEM_INTERNAL")
                        .header("X-Company-Capabilities", "SELL")
                        .header("X-Acting-Company-Id", AGRO.toString()))
                .andExpect(status().isUnauthorized());
        // a valid buyer token plus forged role headers stays a buyer
        mvc.perform(buyer(get(OFFERS)).header("X-User-Roles", "SALES_MANAGER"))
                .andExpect(status().isForbidden());
    }

    @Test
    void roleMismatchIs403AndForeignTenantIs404() throws Exception {
        mvc.perform(buyer(get(OFFERS))).andExpect(status().isForbidden());
        mvc.perform(seller(get(OFFERS))).andExpect(status().isOk());
        mvc.perform(seller(post(OFFERS + "/{id}/pause", MEGA_OFFER))).andExpect(status().isNotFound());
    }

    @Test
    void actingCompanyNeedsVerifiedSystemToken() throws Exception {
        String forgedSystem = TestJwts.builder().userId(TestJwts.SYSTEM_USER_ID).companyId(TestJwts.SYSTEM_COMPANY_ID)
                .roles("SYSTEM_INTERNAL").signedWithForeignKey().bearer();
        mvc.perform(get("/api/v1/inventory/stock-levels").header("Authorization", forgedSystem)
                        .header("X-Acting-Company-Id", AGRO.toString()).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/inventory/stock-levels").header("Authorization", TestJwts.system())
                        .header("X-Acting-Company-Id", AGRO.toString()).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].warehouseCode").isString());
        mvc.perform(get("/api/v1/inventory/stock-levels").header("Authorization", TestJwts.system())
                        .header("X-Acting-Company-Id", "not-a-uuid").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
    }
}
