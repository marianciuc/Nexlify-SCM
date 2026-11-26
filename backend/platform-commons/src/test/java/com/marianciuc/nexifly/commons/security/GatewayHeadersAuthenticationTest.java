package com.marianciuc.nexifly.commons.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.marianciuc.nexifly.commons.testapp.ContainersSupport;
import com.marianciuc.nexifly.commons.testapp.TestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** Headers → Authentication with ROLE_* authorities inside the service's own SecurityFilterChain. */
@SpringBootTest(classes = TestApplication.class)
@AutoConfigureMockMvc
class GatewayHeadersAuthenticationTest extends ContainersSupport {

    @Autowired
    MockMvc mvc;

    @Test
    void roleHeaderSatisfiesPreAuthorizeAndExposesTenant() throws Exception {
        UUID company = UUID.randomUUID();
        mvc.perform(get("/test/purchaser")
                        .header(GatewayHeaders.USER_ID, UUID.randomUUID().toString())
                        .header(GatewayHeaders.TENANT_ID, company.toString())
                        .header(GatewayHeaders.USER_ROLES, "COMPANY_ADMIN, purchaser"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(company.toString()));
    }

    @Test
    void otherRoleIsForbidden() throws Exception {
        mvc.perform(get("/test/purchaser")
                        .header(GatewayHeaders.USER_ID, UUID.randomUUID().toString())
                        .header(GatewayHeaders.TENANT_ID, UUID.randomUUID().toString())
                        .header(GatewayHeaders.USER_ROLES, "SALES_MANAGER"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN_ROLE"));
    }

    @Test
    void missingIdentityIsUnauthorized() throws Exception {
        mvc.perform(get("/test/purchaser"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
    }

    @Test
    void malformedUserIdStaysAnonymous() throws Exception {
        mvc.perform(get("/test/purchaser")
                        .header(GatewayHeaders.USER_ID, "not-a-uuid")
                        .header(GatewayHeaders.USER_ROLES, "PURCHASER"))
                .andExpect(status().isUnauthorized());
    }
}
