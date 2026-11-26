package com.marianciuc.nexifly.commons.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.commons.testapp.ContainersSupport;
import com.marianciuc.nexifly.commons.testapp.TestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Secret configured: identity headers only count with a valid X-Internal-Auth, inside the real filter chain. */
@SpringBootTest(classes = TestApplication.class, properties = "nexlify.security.internal-secret=it-secret")
@AutoConfigureMockMvc
class SignedGatewayHeadersTest extends ContainersSupport {

    @Autowired
    MockMvc mvc;

    @Test
    void signedHeadersAuthenticate() throws Exception {
        String user = UUID.randomUUID().toString();
        String company = UUID.randomUUID().toString();
        String signature = InternalAuthSigner.sign("it-secret", user, company, "PURCHASER", "BUY",
                Instant.now().getEpochSecond());
        mvc.perform(get("/test/purchaser")
                        .header(GatewayHeaders.USER_ID, user)
                        .header(GatewayHeaders.TENANT_ID, company)
                        .header(GatewayHeaders.USER_ROLES, "PURCHASER")
                        .header(GatewayHeaders.COMPANY_CAPABILITIES, "BUY")
                        .header(GatewayHeaders.INTERNAL_AUTH, signature))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(company));
    }

    @Test
    void unsignedHeadersAre401Unauthenticated() throws Exception {
        mvc.perform(get("/test/purchaser")
                        .header(GatewayHeaders.USER_ID, UUID.randomUUID().toString())
                        .header(GatewayHeaders.USER_ROLES, "PURCHASER"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.correlationId").exists());
    }

    @Test
    void noIdentityHeadersReachPublicEndpoints() throws Exception {
        mvc.perform(get("/test/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
    }
}
