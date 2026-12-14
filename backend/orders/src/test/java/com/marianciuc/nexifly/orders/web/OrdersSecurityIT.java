package com.marianciuc.nexifly.orders.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.orders.support.FakeOfferCatalog;
import com.marianciuc.nexifly.orders.support.IntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * ADR-005 consequences on the orders chain, one smoke per controller family (the generic resource-server behaviour
 * is covered in platform-commons {@code JwtResourceServerTest}): no / forged / expired / wrong-issuer token → 401,
 * client-sent identity headers without a token → 401, identity headers next to a token are ignored, wrong role →
 * 403, {@code X-Acting-Company-Id} only for {@code SYSTEM_INTERNAL}.
 */
@AutoConfigureMockMvc
class OrdersSecurityIT extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    static Stream<MockHttpServletRequestBuilder> endpoints() {
        return Stream.of(
                get("/api/v1/orders"),
                post("/api/v1/checkout/quote").contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"),
                get("/api/v1/disputes"),
                get("/api/v1/risk/reviews"),
                post("/api/v1/orders/imports").contentType(MediaType.APPLICATION_JSON).content("{}"));
    }

    @ParameterizedTest
    @MethodSource("endpoints")
    void noTokenIsUnauthorized(MockHttpServletRequestBuilder b) throws Exception {
        mvc.perform(b).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @ParameterizedTest
    @MethodSource("endpoints")
    void clientIdentityHeadersWithoutTokenAreUnauthorized(MockHttpServletRequestBuilder b) throws Exception {
        mvc.perform(b.header("X-User-Id", UUID.randomUUID().toString())
                        .header("X-Tenant-Id", UUID.randomUUID().toString())
                        .header("X-User-Roles", "PURCHASER,SYSTEM_INTERNAL,PLATFORM_MODERATOR")
                        .header("X-Company-Capabilities", "BUY")
                        .header("X-Acting-Company-Id", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void forgedExpiredAndWrongIssuerTokensAreUnauthorized() throws Exception {
        UUID company = UUID.randomUUID();
        for (String bearer : new String[] {
                TestJwts.builder().companyId(company).roles("PURCHASER").signedWithForeignKey().bearer(),
                TestJwts.builder().companyId(company).roles("PURCHASER").expired().bearer(),
                TestJwts.builder().companyId(company).roles("PURCHASER").issuer("http://evil.example/realms/nexlify").bearer(),
                "Bearer not-a-jwt"}) {
            mvc.perform(get("/api/v1/orders").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void wrongRoleIsForbidden() throws Exception {
        UUID company = UUID.randomUUID();
        mvc.perform(post("/api/v1/checkout/quote").contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}")
                        .header(HttpHeaders.AUTHORIZATION, TestJwts.bearer(UUID.randomUUID().toString(),
                                company.toString(), "SALES_MANAGER", "SELL")))
                .andExpect(status().isForbidden());
        // identity headers cannot upgrade the token's role
        mvc.perform(get("/api/v1/risk/reviews")
                        .header(HttpHeaders.AUTHORIZATION, TestJwts.bearer(UUID.randomUUID().toString(),
                                company.toString(), "PURCHASER", "BUY"))
                        .header("X-User-Roles", "FINANCE_OFFICER"))
                .andExpect(status().isForbidden());
    }

    @Test
    void actingCompanyHeaderIsIgnoredForEndUsersAndRequiredForSystem() throws Exception {
        UUID buyer = UUID.randomUUID();
        String body = "{\"externalRef\":\"SEC-1\",\"deliveryLocationId\":\"loc-main\",\"lines\":[{\"offerId\":\""
                + FakeOfferCatalog.NPK + "\",\"quantity\":10}]}";
        // end user + acting header → still not the system role
        mvc.perform(post("/api/v1/orders/imports").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header(HttpHeaders.AUTHORIZATION, TestJwts.bearer(UUID.randomUUID().toString(),
                                buyer.toString(), "PURCHASER,COMPANY_ADMIN", "BUY"))
                        .header("X-Acting-Company-Id", buyer.toString()))
                .andExpect(status().isForbidden());
        // system token without the header: the platform company never becomes the buyer
        mvc.perform(post("/api/v1/orders/imports").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header(HttpHeaders.AUTHORIZATION, TestJwts.system()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/orders/imports").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header(HttpHeaders.AUTHORIZATION, TestJwts.system())
                        .header("X-Acting-Company-Id", buyer.toString()))
                .andExpect(status().isCreated());
    }

    @Test
    void placedByComesFromTheTokenNotFromAHeader() throws Exception {
        UUID buyer = UUID.randomUUID();
        String body = "{\"locationId\":\"loc-main\",\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.NPK
                + "\",\"quantity\":10}],\"windows\":{},\"quoteIds\":[]}";
        String response = mvc.perform(post("/api/v1/checkout").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("Idempotency-Key", "sec-" + UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, TestJwts.builder().companyId(buyer).roles("PURCHASER")
                                .capabilities("BUY").email("jwt@buyer.test").bearer())
                        .header("X-User-Email", "forged@evil.test"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode order = json.readTree(response).path("orders").get(0);
        assertThat(order.path("placedBy").toString()).contains("jwt@buyer.test").doesNotContain("forged@evil.test");
    }
}
