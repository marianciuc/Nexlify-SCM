package com.marianciuc.nexifly.users;

import org.junit.jupiter.api.Tag;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.startsWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.marianciuc.nexifly.commons.test.TestJwts;
import java.util.Set;

import com.marianciuc.nexifly.users.auth.KeycloakAdminClient;
import com.marianciuc.nexifly.users.auth.SessionStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Contract tests against the seeded demo data (profile {@code local}): field names and enum values must match the
 * frontend TS types listed in docs/contracts/frontend-api-map.md §2. Identity = a Keycloak-shaped JWT
 * ({@link TestJwts}, ADR-005), as forwarded by the gateway; Keycloak itself is faked ({@link TestKeycloak}).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class UsersApiIntegrationTest {

    static final String PLATFORM = "00000000-0000-0000-0000-000000000001";
    static final String BALTYK = "00000000-0000-0000-0000-000000000010";
    static final String PURCHASER = "10000000-0000-0000-0000-000000000012";
    static final String BALTYK_ADMIN = "10000000-0000-0000-0000-000000000011";
    static final String VERIFIER = "10000000-0000-0000-0000-000000000003";
    static final String PLATFORM_ADMIN = "10000000-0000-0000-0000-000000000001";
    static final String MODERATOR = "10000000-0000-0000-0000-000000000002";

    @Autowired
    MockMvc mvc;
    @Autowired
    StringRedisTemplate redis;
    @Autowired
    TestKeycloak.FakeKeycloakClient keycloak;
    @Autowired
    KeycloakAdminClient keycloakAdmin;

    static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, String userId, String tenant, String roles,
                                            String caps) {
        return b.header("Authorization", TestJwts.bearer(userId, tenant, roles, caps));
    }

    static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
        return b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    // ------------------------------------------------------------------------------------------ auth

    @Test
    void loginReturnsTokenPairAndUserObject() throws Exception {
        mvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"purchaser@baltyk.pl\",\"password\":\"Demo1234!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access_token", startsWith("opq_acc_")))
                .andExpect(jsonPath("$.refresh_token", startsWith("opq_ref_")))
                .andExpect(jsonPath("$.expires_in", allOf(greaterThan(200), lessThanOrEqualTo(300))))
                .andExpect(jsonPath("$.user.id").value(PURCHASER))
                .andExpect(jsonPath("$.user.email").value("purchaser@baltyk.pl"))
                .andExpect(jsonPath("$.user.firstName").value("Joanna"))
                .andExpect(jsonPath("$.user.lastName").value("Wiśniewska"))
                .andExpect(jsonPath("$.user.companyId").value(BALTYK))
                .andExpect(jsonPath("$.user.companyName").value("Hurtownia Bałtyk sp. z o.o."))
                .andExpect(jsonPath("$.user.roles[0]").value("PURCHASER"))
                .andExpect(jsonPath("$.user.companyCapabilities[0]").value("BUY"))
                .andExpect(jsonPath("$.user.securityScopes").isArray());
    }

    @Test
    void wrongPasswordIs401WithCode() throws Exception {
        mvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"purchaser@baltyk.pl\",\"password\":\"nope\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.correlationId").exists());
    }

    @Test
    void refreshRotatesTokensAndOldRefreshTokenIsDead() throws Exception {
        String body = mvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"admin@baltyk.pl\",\"password\":\"Demo1234!\"}"))
                .andReturn().getResponse().getContentAsString();
        String refresh = JsonPath.read(body, "$.refresh_token");
        mvc.perform(json(post("/api/v1/auth/refresh"), "{\"refresh_token\":\"" + refresh + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.companyId").value(BALTYK))
                .andExpect(jsonPath("$.refresh_token", startsWith("opq_ref_")));
        mvc.perform(json(post("/api/v1/auth/refresh"), "{\"refresh_token\":\"" + refresh + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REFRESH_INVALID"));
    }

    @Test
    void meAndSessionsUseTheSessionJwtAndLogoutRevokesIt() throws Exception {
        String body = mvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"finance@baltyk.pl\",\"password\":\"Demo1234!\"}")
                        .header("User-Agent", "Mozilla/5.0 (Macintosh; Mac OS X) Chrome/131"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String access = JsonPath.read(body, "$.access_token");
        // what the gateway forwards: the session's Keycloak JWT
        String jwt = sessionJwt(access);
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("finance@baltyk.pl"))
                .andExpect(jsonPath("$.companyCapabilities[0]").value("BUY"));
        mvc.perform(get("/api/v1/auth/sessions").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.current == true)].kind").value(hasItem("desktop")))
                .andExpect(jsonPath("$[0].device").exists());
        mvc.perform(get("/api/v1/auth/logout").header("Authorization", "Bearer " + jwt)).andExpect(status().isNoContent());
        assertThat(redis.hasKey(SessionStore.ACCESS_KEY + access)).isFalse();
        assertThat(keycloak.loggedOut).isNotEmpty();
    }

    @Test
    void loginStoresVerifiedKeycloakJwtInTheRedisSession() throws Exception {
        String body = mvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"purchaser@baltyk.pl\",\"password\":\"Demo1234!\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Jwt jwt = TestJwts.decode(sessionJwt(JsonPath.read(body, "$.access_token")));
        assertThat(jwt.getClaimAsString("user_id")).isEqualTo(PURCHASER);
        assertThat(jwt.getClaimAsString("company_id")).isEqualTo(BALTYK);
        assertThat(jwt.getClaimAsStringList("capabilities")).containsExactly("BUY");
        Long ttl = redis.getExpire(SessionStore.ACCESS_KEY + JsonPath.read(body, "$.access_token"));
        assertThat(ttl).isBetween(1L, 300L);
    }

    @Test
    void refreshRotatesTheKeycloakJwtToo() throws Exception {
        String body = mvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"sales@agropol.pl\",\"password\":\"Demo1234!\"}"))
                .andReturn().getResponse().getContentAsString();
        String firstJwt = sessionJwt(JsonPath.read(body, "$.access_token"));
        String refreshed = mvc.perform(json(post("/api/v1/auth/refresh"), "{\"refresh_token\":\"" + JsonPath.read(body, "$.refresh_token") + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String secondJwt = sessionJwt(JsonPath.read(refreshed, "$.access_token"));
        assertThat(secondJwt).isNotEqualTo(firstJwt);
        assertThat(TestJwts.decode(secondJwt).getClaimAsString("sid")).isEqualTo(TestJwts.decode(firstJwt).getClaimAsString("sid"));
        assertThat(redis.hasKey(SessionStore.ACCESS_KEY + JsonPath.read(body, "$.access_token"))).isFalse();
    }

    @Test
    void staleKeycloakClaimsAreSyncedAndRefreshedOnLogin() throws Exception {
        keycloak.staleOnce.add("warehouse@agropol.pl");
        String body = mvc.perform(json(post("/api/v1/auth/login"), "{\"email\":\"warehouse@agropol.pl\",\"password\":\"Demo1234!\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(TestJwts.decode(sessionJwt(JsonPath.read(body, "$.access_token"))).getClaimAsStringList("capabilities"))
                .containsExactly("SELL");
        verify(keycloakAdmin, atLeastOnce()).updateUser(eq("kc-user"), any());
        verify(keycloakAdmin, atLeastOnce()).setRealmRoles(eq("kc-user"), eq(Set.of("WAREHOUSE_OPERATOR")));
    }

    @Test
    void forgedExpiredOrHeaderOnlyIdentityIsRejected() throws Exception {
        mvc.perform(get("/api/v1/companies/me").header("Authorization",
                        TestJwts.builder().userId(PURCHASER).companyId(BALTYK).roles("PURCHASER").signedWithForeignKey().bearer()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get("/api/v1/companies/me").header("Authorization",
                        TestJwts.builder().userId(PURCHASER).companyId(BALTYK).roles("PURCHASER").expired().bearer()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/companies/me").header("X-User-Id", PURCHASER).header("X-Tenant-Id", BALTYK)
                        .header("X-User-Roles", "PURCHASER").header("X-Company-Capabilities", "BUY"))
                .andExpect(status().isUnauthorized());
        // a valid token wins over spoofed headers: tenant comes from the company_id claim
        mvc.perform(as(get("/api/v1/companies/me"), PURCHASER, BALTYK, "PURCHASER", "BUY")
                        .header("X-Tenant-Id", "00000000-0000-0000-0000-000000000020"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(BALTYK));
    }

    private String sessionJwt(String opaqueAccess) throws Exception {
        String raw = redis.opsForValue().get(SessionStore.ACCESS_KEY + opaqueAccess);
        assertThat(raw).isNotNull();
        return JsonPath.read(raw, "$.keycloakJwt");
    }

    @Test
    void invitationInfoAndExpiredOrUnknownToken() throws Exception {
        mvc.perform(get("/api/v1/auth/invitations/demo-invite-baltyk"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("nowy.zakupowiec@baltyk.pl"))
                .andExpect(jsonPath("$.companyName").value("Hurtownia Bałtyk sp. z o.o."))
                .andExpect(jsonPath("$.expired").value(false));
        mvc.perform(get("/api/v1/auth/invitations/unknown")).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------------------------------ companies/me

    @Test
    void companyMeRequiresIdentity() throws Exception {
        mvc.perform(get("/api/v1/companies/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void companyStatusProfileLocationsEmployees() throws Exception {
        mvc.perform(as(get("/api/v1/companies/me"), PURCHASER, BALTYK, "PURCHASER", "BUY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(BALTYK))
                .andExpect(jsonPath("$.status").value("VERIFIED"));
        mvc.perform(as(get("/api/v1/companies/me/profile"), BALTYK_ADMIN, BALTYK, "COMPANY_ADMIN", "BUY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nip").value("5833012343"))
                .andExpect(jsonPath("$.capabilities[0]").value("BUY"))
                .andExpect(jsonPath("$.bank.whitelist").value("MATCH"))
                .andExpect(jsonPath("$.paymentTermDays").value(30));
        mvc.perform(as(get("/api/v1/companies/me/locations"), PURCHASER, BALTYK, "PURCHASER", "BUY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(3))))
                .andExpect(jsonPath("$[0].kind").value("DEFAULT"))
                .andExpect(jsonPath("$[0].hasGeo").value(true))
                .andExpect(jsonPath("$[0].geo.lat").exists())
                .andExpect(jsonPath("$[0].address").exists());
        mvc.perform(as(get("/api/v1/companies/me/users"), BALTYK_ADMIN, BALTYK, "COMPANY_ADMIN", "BUY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].roles[0]").value("OWNER"))
                .andExpect(jsonPath("$[?(@.status == 'INVITED')].inviteExpiresInHours").exists());
        // purchaser may not manage employees
        mvc.perform(as(get("/api/v1/companies/me/users"), PURCHASER, BALTYK, "PURCHASER", "BUY"))
                .andExpect(status().isForbidden());
    }

    @Test
    void roleWithoutCompanyCapabilityIs422() throws Exception {
        mvc.perform(json(as(post("/api/v1/companies/me/users/invitations"), BALTYK_ADMIN, BALTYK, "COMPANY_ADMIN", "BUY"),
                        "{\"email\":\"sprzedaz@baltyk.pl\",\"name\":\"Ola Sprzedaż\",\"roles\":[\"SALES\"]}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED_FOR_COMPANY"));
    }

    @Test
    void foreignLocationIs404() throws Exception {
        // Mega-Trade's location id used with the Bałtyk tenant
        mvc.perform(as(post("/api/v1/companies/me/locations/20000000-0000-0000-0000-000000000031/default"), BALTYK_ADMIN,
                        BALTYK, "COMPANY_ADMIN", "BUY"))
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------------------------------ registration

    @Test
    void registrationFlow() throws Exception {
        mvc.perform(get("/api/v1/companies/validate-tax-id").param("nip", "1234567890"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("NIP_INVALID"));
        mvc.perform(get("/api/v1/companies/validate-tax-id").param("nip", "5833012343"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TAX_ID_TAKEN"))
                .andExpect(jsonPath("$.errors[0].field").value("nip"));
        mvc.perform(get("/api/v1/companies/validate-tax-id").param("nip", "676-000-00-55"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nip").value("6760000055"))
                .andExpect(jsonPath("$.vatActive").value(true));
        mvc.perform(json(post("/api/v1/companies/register"), """
                        {"name":"Nowa Firma sp. z o.o.","tax_id":"6760000055","email":"szef@nowafirma.pl",
                         "address":{"street":"ul. Nowa 1, 00-950 Warszawa"},"admin":{"name":"Ala Nowa","phone":"+48 600"},
                         "capabilities":["BUY","SELL"]}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.companyId").exists())
                .andExpect(jsonPath("$.email").value("szef@nowafirma.pl"));
        mvc.perform(json(post("/api/v1/companies/register"), """
                        {"name":"Inna","tax_id":"6760000061","email":"szef@nowafirma.pl",
                         "address":{"street":"ul. X 1"},"admin":{"name":"B"},"capabilities":["BUY"]}"""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
    }

    // ------------------------------------------------------------------------------------------ KYB

    @Test
    void officerQueueAndDecisions() throws Exception {
        mvc.perform(as(get("/api/v1/verification/cases"), VERIFIER, PLATFORM, "VERIFICATION_OFFICER", "PLATFORM,CARRY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.companyName == 'Pomorze Bud sp. z o.o.')].registries[0].registry").exists());
        mvc.perform(as(get("/api/v1/verification/cases/stats"), VERIFIER, PLATFORM, "VERIFICATION_OFFICER", "PLATFORM,CARRY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pending").isNumber());
        // blocking flag (liquidation) → APPROVE refused
        mvc.perform(json(as(patch("/api/v1/verification/cases/30000000-0000-0000-0000-000000000060/decision"), VERIFIER,
                        PLATFORM, "VERIFICATION_OFFICER", "PLATFORM,CARRY"),
                        "{\"decision\":\"APPROVE\",\"capabilities\":[\"BUY\"],\"tier\":\"HIGH\",\"comment\":\"x\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("KYB_BLOCKING_FLAG"));
        // Pomorze Bud (MEDIUM, 20 pts) approved with BUY+SELL
        mvc.perform(json(as(patch("/api/v1/verification/cases/30000000-0000-0000-0000-000000000050/decision"), VERIFIER,
                        PLATFORM, "VERIFICATION_OFFICER", "PLATFORM,CARRY"),
                        "{\"decision\":\"APPROVE\",\"capabilities\":[\"BUY\",\"SELL\"],\"tier\":\"MEDIUM\",\"reverifyAt\":\"2027-11-26\",\"comment\":\"ok\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VERIFIED"))
                .andExpect(jsonPath("$.decision.tier").value("MEDIUM"))
                .andExpect(jsonPath("$.riskFactors[?(@.code == 'YOUNG_COMPANY')].points").value(hasItem(20)));
        // unknown document type in an info request → 415 like the upload (one status per code)
        mvc.perform(json(as(post("/api/v1/verification/cases/30000000-0000-0000-0000-000000000060/info-request"), VERIFIER,
                        PLATFORM, "VERIFICATION_OFFICER", "PLATFORM,CARRY"),
                        "{\"documents\":[\"SELFIE\"],\"message\":\"m\",\"dueInDays\":7}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("DOCUMENT_TYPE_NOT_ALLOWED"));
        // a purchaser cannot read the queue
        mvc.perform(as(get("/api/v1/verification/cases"), PURCHASER, BALTYK, "PURCHASER", "BUY"))
                .andExpect(status().isForbidden());
    }

    @Test
    void companySideVerificationView() throws Exception {
        mvc.perform(as(get("/api/v1/companies/me/verification"), "10000000-0000-0000-0000-000000000041",
                        "00000000-0000-0000-0000-000000000040", "COMPANY_ADMIN", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.documents", hasSize(3)));
    }

    // ------------------------------------------------------------------------------------------ platform

    @Test
    void staffSodAndSettingsAndAudit() throws Exception {
        mvc.perform(as(get("/api/v1/platform/staff"), PLATFORM_ADMIN, PLATFORM, "PLATFORM_ADMIN", "PLATFORM,CARRY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].roles[0]").value("ADM"));
        mvc.perform(json(as(post("/api/v1/platform/staff/invitations"), PLATFORM_ADMIN, PLATFORM, "PLATFORM_ADMIN", "PLATFORM,CARRY"),
                        "{\"email\":\"sod@nexlify.pl\",\"name\":\"S O D\",\"roles\":[\"VER\",\"FIN\"]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SOD_CONFLICT"));
        mvc.perform(as(get("/api/v1/platform/settings"), MODERATOR, PLATFORM, "PLATFORM_MODERATOR", "PLATFORM,CARRY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tariff.baseRatePerKm").value("4.20"))
                .andExpect(jsonPath("$.operations.kybReverifyMonths").value(12));
        mvc.perform(as(get("/api/v1/audit/entries"), MODERATOR, PLATFORM, "PLATFORM_MODERATOR", "PLATFORM,CARRY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].correlationId").exists());
    }

    @Test
    void moderatorBlocksAndUnblocksCompany() throws Exception {
        String nowak = "00000000-0000-0000-0000-000000000040";
        mvc.perform(json(as(post("/api/v1/admin/companies/" + nowak + "/block"), MODERATOR, PLATFORM, "PLATFORM_MODERATOR",
                        "PLATFORM,CARRY"), "{\"reason\":\"FRAUD_SUSPECTED\",\"note\":\"test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.block.reason").value("FRAUD_SUSPECTED"))
                .andExpect(jsonPath("$.kybStatus").value("PENDING"));
        mvc.perform(as(get("/api/v1/companies/me"), "10000000-0000-0000-0000-000000000041", nowak, "COMPANY_ADMIN", ""))
                .andExpect(jsonPath("$.status").value("BLOCKED"));
        mvc.perform(json(as(post("/api/v1/admin/companies/" + nowak + "/unblock"), MODERATOR, PLATFORM, "PLATFORM_MODERATOR",
                        "PLATFORM,CARRY"), "{\"note\":\"ok\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.block").doesNotExist());
        // platform admin is read-only on companies (03 §5.1: block = MOD only)
        mvc.perform(json(as(post("/api/v1/admin/companies/" + nowak + "/block"), PLATFORM_ADMIN, PLATFORM, "PLATFORM_ADMIN",
                        "PLATFORM,CARRY"), "{\"reason\":\"OTHER\",\"note\":\"x\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/admin/companies/stats"), PLATFORM_ADMIN, PLATFORM, "PLATFORM_ADMIN", "PLATFORM,CARRY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").isNumber());
    }

    @Test
    void billingProfileForSystemCaller() throws Exception {
        mvc.perform(as(get("/api/v1/companies/" + BALTYK + "/billing-profile"), "00000000-0000-0000-0000-00000000000b", "",
                        "SYSTEM_INTERNAL", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nip").value("5833012343"))
                .andExpect(jsonPath("$.address.city").value("Gdańsk"))
                .andExpect(jsonPath("$.verified").value(true));
        mvc.perform(as(get("/api/v1/companies/" + BALTYK + "/billing-profile"), PURCHASER, "00000000-0000-0000-0000-000000000020",
                        "PURCHASER", "BUY"))
                .andExpect(status().isForbidden());
    }

    @Test
    void locationsByCompanyIdForSystemAndOwnCompanyOnly() throws Exception {
        mvc.perform(as(get("/api/v1/companies/" + BALTYK + "/locations"), "00000000-0000-0000-0000-00000000000b", "",
                        "SYSTEM_INTERNAL", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").exists());
        mvc.perform(as(get("/api/v1/companies/" + BALTYK + "/locations"), PURCHASER, BALTYK, "PURCHASER", "BUY"))
                .andExpect(status().isOk());
        mvc.perform(as(get("/api/v1/companies/" + BALTYK + "/locations"), PURCHASER, "00000000-0000-0000-0000-000000000020",
                        "PURCHASER", "BUY"))
                .andExpect(status().isForbidden());
    }
}
