package com.marianciuc.nexifly.users;

import org.junit.jupiter.api.Tag;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** ADR-022: outside `local`/`test` password login does not exist (404), SSO remains. */
@SpringBootTest(properties = "nexlify.auth.password-login.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class PasswordLoginDisabledTest {

    @Autowired
    MockMvc mvc;

    @Test
    void loginIs404WithCode() throws Exception {
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"purchaser@baltyk.pl\",\"password\":\"Demo1234!\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("AUTH_PASSWORD_LOGIN_DISABLED"));
    }

    @Test
    void ssoCodeExchangeStillWorks() throws Exception {
        mvc.perform(post("/api/v1/auth/exchange-code").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"sso-purchaser@baltyk.pl\",\"redirectUri\":\"http://localhost:3000/auth/callback\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value("purchaser@baltyk.pl"));
    }

    @Test
    void ssoCodeExchangeVerifiesTheIdTokenNonce() throws Exception {
        String nonce = "n".repeat(43);
        mvc.perform(post("/api/v1/auth/exchange-code").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"sso-purchaser@baltyk.pl;nonce=" + nonce
                                + "\",\"redirectUri\":\"http://localhost:3000/auth/callback\",\"nonce\":\"" + nonce + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/exchange-code").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"sso-purchaser@baltyk.pl;nonce=other-nonce-other-nonce\""
                                + ",\"redirectUri\":\"http://localhost:3000/auth/callback\",\"nonce\":\"" + nonce + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_NONCE_MISMATCH"));
    }
}
