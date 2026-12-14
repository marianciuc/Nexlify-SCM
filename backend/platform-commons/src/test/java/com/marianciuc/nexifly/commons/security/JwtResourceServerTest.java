package com.marianciuc.nexifly.commons.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.commons.testapp.ContainersSupport;
import com.marianciuc.nexifly.commons.testapp.TestApplication;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

/**
 * ADR-005 consequences inside the service's own SecurityFilterChain (commons customizer): JWT claims → principal
 * and ROLE_* authorities; no token → 401, forged / expired / wrong-issuer / claim-less token → 401, role mismatch →
 * 403, client-sent identity headers are ignored.
 */
@SpringBootTest(classes = TestApplication.class)
@AutoConfigureMockMvc
class JwtResourceServerTest extends ContainersSupport {

    @Autowired
    MockMvc mvc;

    @Test
    void roleClaimSatisfiesPreAuthorizeAndExposesTenant() throws Exception {
        UUID company = UUID.randomUUID();
        mvc.perform(get("/test/purchaser").header(HttpHeaders.AUTHORIZATION,
                        TestJwts.builder().companyId(company).roles("COMPANY_ADMIN", "PURCHASER").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(company.toString()));
    }

    @Test
    void principalNameAndAuthoritiesComeFromClaimsOnly() throws Exception {
        UUID user = UUID.randomUUID();
        mvc.perform(get("/test/whoami")
                        .header(HttpHeaders.AUTHORIZATION, TestJwts.builder().userId(user).roles("PURCHASER")
                                .claim("realm_access", java.util.Map.of("roles",
                                        java.util.List.of("PURCHASER", "offline_access", "default-roles-nexlify")))
                                .bearer())
                        .header("X-User-Id", UUID.randomUUID().toString())
                        .header("X-User-Roles", "PLATFORM_ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(user.toString()))
                .andExpect(jsonPath("$.authorities", Matchers.contains("ROLE_PURCHASER")));
    }

    @Test
    void otherRoleIsForbidden() throws Exception {
        mvc.perform(get("/test/purchaser").header(HttpHeaders.AUTHORIZATION,
                        TestJwts.builder().companyId(UUID.randomUUID()).roles("SALES_MANAGER").bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_ROLE"));
    }

    @Test
    void missingTokenIsUnauthorized() throws Exception {
        mvc.perform(get("/test/purchaser"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
    }

    @Test
    void identityHeadersWithoutTokenAreIgnored() throws Exception {
        mvc.perform(get("/test/purchaser")
                        .header("X-User-Id", UUID.randomUUID().toString())
                        .header("X-Tenant-Id", UUID.randomUUID().toString())
                        .header("X-User-Roles", "PURCHASER"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void forgedTokenIsUnauthorized() throws Exception {
        expectInvalid(TestJwts.builder().roles("PURCHASER").signedWithForeignKey().bearer());
    }

    @Test
    void expiredTokenIsUnauthorized() throws Exception {
        expectInvalid(TestJwts.builder().roles("PURCHASER").expired().bearer());
    }

    @Test
    void wrongIssuerIsUnauthorized() throws Exception {
        expectInvalid(TestJwts.builder().roles("PURCHASER").issuer("http://evil.example/realms/nexlify").bearer());
    }

    @Test
    void tokenWithoutUserIdIsUnauthorized() throws Exception {
        expectInvalid(TestJwts.builder().roles("PURCHASER").without("user_id").bearer());
    }

    @Test
    void garbageTokenIsUnauthorized() throws Exception {
        expectInvalid("Bearer opq_acc_not-a-jwt");
    }

    private void expectInvalid(String authorization) throws Exception {
        mvc.perform(get("/test/purchaser").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, Matchers.startsWith("Bearer")))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }
}
