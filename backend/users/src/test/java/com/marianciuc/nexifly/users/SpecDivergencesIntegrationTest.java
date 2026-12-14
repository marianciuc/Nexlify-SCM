package com.marianciuc.nexifly.users;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.marianciuc.nexifly.commons.test.TestJwts;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * Spec ↔ code alignment against the seeded demo data: KYB document files (vault 37 §3.1, §7, §10, T-KYB-05), the
 * internal opaque-token introspection (vault 31 §5) and the credit limit read side (vault 32 §4). Same context as
 * {@link UsersApiIntegrationTest} (cached).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class SpecDivergencesIntegrationTest {

    static final String PLATFORM = "00000000-0000-0000-0000-000000000001";
    static final String VERIFIER = "10000000-0000-0000-0000-000000000003";
    static final String MODERATOR = "10000000-0000-0000-0000-000000000002";
    static final String BALTYK = "00000000-0000-0000-0000-000000000010";
    static final String PURCHASER = "10000000-0000-0000-0000-000000000012";
    /** PENDING company with an open case 30…040 (seed). */
    static final String PENDING_CO = "00000000-0000-0000-0000-000000000040";
    static final String PENDING_ADMIN = "10000000-0000-0000-0000-000000000041";
    static final String PENDING_CASE = "30000000-0000-0000-0000-000000000040";
    static final String OTHER_CASE = "30000000-0000-0000-0000-000000000050";

    static final byte[] PDF = "%PDF-1.7\n1 0 obj << /Type /Catalog >> endobj\n%%EOF\n".getBytes();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    StringRedisTemplate redis;

    static <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B b, String userId, String tenant, String roles) {
        return b.header("Authorization", TestJwts.bearer(userId, tenant, roles, ""));
    }

    static <B extends AbstractMockHttpServletRequestBuilder<B>> B admin(B b) {
        return as(b, PENDING_ADMIN, PENDING_CO, "COMPANY_ADMIN");
    }

    static <B extends AbstractMockHttpServletRequestBuilder<B>> B officer(B b) {
        return as(b, VERIFIER, PLATFORM, "VERIFICATION_OFFICER");
    }

    // ------------------------------------------------------------------------------------- KYB documents (note 37)

    @Test
    void documentIsStoredWithItsBytesDownloadableByOwnerAndOfficerWithAccessLog() throws Exception {
        String body = mvc.perform(admin(multipart("/api/v1/companies/me/verification/documents")
                        .file(new MockMultipartFile("file", "C:\\scans\\pełnomocnictwo.pdf", "application/octet-stream", PDF))
                        .param("type", "POWER_OF_ATTORNEY")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[?(@.type == 'POWER_OF_ATTORNEY')].status").value(hasItem("UPLOADED")))
                .andExpect(jsonPath("$.documents[?(@.type == 'POWER_OF_ATTORNEY')].mime").value(hasItem("application/pdf")))
                .andExpect(jsonPath("$.documents[?(@.type == 'POWER_OF_ATTORNEY')].fileName")
                        .value(hasItem("pełnomocnictwo.pdf")))
                .andReturn().getResponse().getContentAsString();
        String sha = JsonPath.<java.util.List<String>>read(body,
                "$.documents[?(@.type == 'POWER_OF_ATTORNEY')].sha256").getFirst();
        assertThat(sha).hasSize(64);

        byte[] own = mvc.perform(admin(get("/api/v1/companies/me/verification/documents/POWER_OF_ATTORNEY/file")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("ETag", "\"" + sha + "\""))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(own).isEqualTo(PDF);

        // the officer finds the document on the case card and downloads it; each view is logged
        String card = mvc.perform(officer(get("/api/v1/verification/cases/" + PENDING_CASE)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String docId = JsonPath.<java.util.List<String>>read(card,
                "$.documents[?(@.type == 'POWER_OF_ATTORNEY')].id").getFirst();
        assertThat(JsonPath.<java.util.List<String>>read(card,
                "$.documents[?(@.type == 'POWER_OF_ATTORNEY')].mime")).containsExactly("application/pdf");
        Integer before = jdbc.queryForObject("SELECT count(*) FROM users.document_access_log WHERE document_id = ?",
                Integer.class, UUID.fromString(docId));
        byte[] viewed = mvc.perform(officer(get("/api/v1/verification/cases/" + PENDING_CASE + "/documents/" + docId)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(viewed).isEqualTo(PDF);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users.document_access_log WHERE document_id = ?",
                Integer.class, UUID.fromString(docId))).isEqualTo(before + 1);

        // a document of another company through a foreign case → 404; moderator / purchaser may not download
        mvc.perform(officer(get("/api/v1/verification/cases/" + OTHER_CASE + "/documents/" + docId)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOCUMENT_NOT_FOUND"));
        mvc.perform(as(get("/api/v1/verification/cases/" + PENDING_CASE + "/documents/" + docId), MODERATOR, PLATFORM,
                        "PLATFORM_MODERATOR"))
                .andExpect(status().isForbidden());
        // another company's admin only sees its own documents (tenant from the JWT)
        mvc.perform(as(get("/api/v1/companies/me/verification/documents/POWER_OF_ATTORNEY/file"),
                        "10000000-0000-0000-0000-000000000011", BALTYK, "COMPANY_ADMIN"))
                .andExpect(status().isNotFound());
    }

    @Test
    void uploadChecksSignatureSizeAndMultipart() throws Exception {
        byte[] exe = {'M', 'Z', (byte) 0x90, 0, 3, 0, 0, 0};
        mvc.perform(admin(multipart("/api/v1/companies/me/verification/documents")
                        .file(new MockMultipartFile("file", "faktura.pdf", "application/pdf", exe))
                        .param("type", "BANK_CONFIRMATION")))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("DOCUMENT_TYPE_NOT_ALLOWED"));
        mvc.perform(admin(multipart("/api/v1/companies/me/verification/documents")
                        .file(new MockMultipartFile("file", "a.pdf", "application/pdf", PDF))
                        .param("type", "SELFIE")))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("DOCUMENT_TYPE_NOT_ALLOWED"));
        mvc.perform(admin(multipart("/api/v1/companies/me/verification/documents").param("type", "KRS_EXTRACT")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DOCUMENT_FILE_REQUIRED"));
        byte[] big = new byte[10_485_761];
        System.arraycopy(PDF, 0, big, 0, PDF.length);
        mvc.perform(admin(multipart("/api/v1/companies/me/verification/documents")
                        .file(new MockMultipartFile("file", "big.pdf", "application/pdf", big))
                        .param("type", "KRS_EXTRACT")))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("DOCUMENT_TOO_LARGE"));
        // the former JSON metadata-only upload is refused
        mvc.perform(admin(post("/api/v1/companies/me/verification/documents")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"KRS_EXTRACT\",\"fileName\":\"krs.pdf\",\"sizeBytes\":1000}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("DOCUMENT_MULTIPART_REQUIRED"));
        // only COMPANY_ADMIN uploads
        mvc.perform(as(multipart("/api/v1/companies/me/verification/documents")
                        .file(new MockMultipartFile("file", "a.pdf", "application/pdf", PDF))
                        .param("type", "KRS_EXTRACT"), PURCHASER, BALTYK, "PURCHASER"))
                .andExpect(status().isForbidden());
    }

    @Test
    void pngUploadCanBeWithdrawnUntilAccepted() throws Exception {
        byte[] png = Arrays.copyOf(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}, 64);
        mvc.perform(admin(multipart("/api/v1/companies/me/verification/documents")
                        .file(new MockMultipartFile("file", "konto.png", "image/png", png))
                        .param("type", "BANK_CONFIRMATION")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[?(@.type == 'BANK_CONFIRMATION')].mime").value(hasItem("image/png")));
        mvc.perform(admin(delete("/api/v1/companies/me/verification/documents/BANK_CONFIRMATION")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[?(@.type == 'BANK_CONFIRMATION')].fileName")
                        .value(hasItem(org.hamcrest.Matchers.nullValue())));
        mvc.perform(admin(get("/api/v1/companies/me/verification/documents/BANK_CONFIRMATION/file")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOCUMENT_NOT_FOUND"));
        mvc.perform(admin(delete("/api/v1/companies/me/verification/documents/BANK_CONFIRMATION")))
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------------------- introspection (note 31 §5)

    @Test
    void introspectionResolvesAnOpaqueSessionForTheSystemIdentityOnly() throws Exception {
        String login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"purchaser@baltyk.pl\",\"password\":\"Demo1234!\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String opaque = JsonPath.read(login, "$.access_token");
        String request = "{\"token\":\"" + opaque + "\"}";

        mvc.perform(post("/internal/token/introspect").header("Authorization", TestJwts.system())
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.sub").value(PURCHASER))
                .andExpect(jsonPath("$.companyId").value(BALTYK))
                .andExpect(jsonPath("$.roles").value(hasItem("PURCHASER")))
                .andExpect(jsonPath("$.exp").isNumber());
        // a user JWT may not introspect; no token → 401
        mvc.perform(post("/internal/token/introspect").header("Authorization", TestJwts.bearer(PURCHASER, BALTYK,
                        "PURCHASER", "BUY")).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isForbidden());
        mvc.perform(post("/internal/token/introspect").contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isUnauthorized());
        // unknown / revoked token → inactive, nothing else disclosed
        mvc.perform(post("/internal/token/introspect").header("Authorization", TestJwts.system())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"opq_acc_unknown\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.sub").doesNotExist());
        redis.delete("opaque:access:" + opaque);
        mvc.perform(post("/internal/token/introspect").header("Authorization", TestJwts.system())
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(jsonPath("$.active").value(false));
    }

    // ------------------------------------------------------------------- internal location upsert (integration import)

    @Test
    void systemUpsertsACompanyLocationWithoutDuplicates() throws Exception {
        String path = "/api/v1/companies/" + BALTYK + "/locations";
        String body = """
                {"name":"Magazyn Import","street":"ul. Portowa 5","postalCode":"80-001","city":"Gdańsk",
                 "contact":"Jan","window":"8-16","liftRequired":true,"externalCode":"ERP-77","source":"IMPORT"}""";
        // only the system identity
        mvc.perform(as(post(path), "10000000-0000-0000-0000-000000000011", BALTYK, "COMPANY_ADMIN")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        int before = JsonPath.<java.util.List<Object>>read(mvc.perform(get(path).header("Authorization", TestJwts.system()))
                .andReturn().getResponse().getContentAsString(), "$").size();

        String created = mvc.perform(post(path).header("Authorization", TestJwts.system())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.name").value("Magazyn Import"))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id");
        String update = body.replace("{\"name\":\"Magazyn Import\"", "{\"id\":\"" + id + "\",\"name\":\"Magazyn Import 2\"");
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(path).header("Authorization", TestJwts.system())
                            .contentType(MediaType.APPLICATION_JSON).content(update))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id))
                    .andExpect(jsonPath("$.name").value("Magazyn Import 2"));
        }
        mvc.perform(get(path).header("Authorization", TestJwts.system()))
                .andExpect(jsonPath("$.length()").value(before + 1));
        // the id of another company's location → 404; unknown company → 404
        mvc.perform(post("/api/v1/companies/" + PENDING_CO + "/locations").header("Authorization", TestJwts.system())
                        .contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("LOCATION_NOT_FOUND"));
        mvc.perform(post("/api/v1/companies/" + UUID.randomUUID() + "/locations").header("Authorization",
                        TestJwts.system()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMPANY_NOT_FOUND"));
        jdbc.update("DELETE FROM users.company_locations WHERE id = ?", UUID.fromString(id));
    }

    // ------------------------------------------------------------------------------- credit limit (note 32 §4)

    @Test
    void creditLimitIsReadableByTheCompanyAndTheSystemOnly() throws Exception {
        mvc.perform(as(get("/api/v1/companies/" + BALTYK + "/credit-limit"), PURCHASER, BALTYK, "PURCHASER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyId").value(BALTYK))
                .andExpect(jsonPath("$.currency").value("PLN"));
        jdbc.update("DELETE FROM users.credit_limits WHERE company_id = ?", UUID.fromString(BALTYK));
        jdbc.update("INSERT INTO users.credit_limits (company_id, credit_limit, credit_used, currency, approved_by, "
                + "approved_at) VALUES (?, 50000.00, 12500.50, 'PLN', 'finance', now())", UUID.fromString(BALTYK));
        mvc.perform(get("/api/v1/companies/" + BALTYK + "/credit-limit").header("Authorization", TestJwts.system()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.creditLimit").value(50000.00))
                .andExpect(jsonPath("$.creditUsed").value(12500.50))
                .andExpect(jsonPath("$.available").value(37499.50));
        mvc.perform(as(get("/api/v1/companies/" + BALTYK + "/credit-limit/check").param("amount", "37499.50"),
                        PURCHASER, BALTYK, "PURCHASER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true));
        mvc.perform(as(get("/api/v1/companies/" + BALTYK + "/credit-limit/check").param("amount", "37499.51"),
                        PURCHASER, BALTYK, "PURCHASER"))
                .andExpect(jsonPath("$.allowed").value(false));
        mvc.perform(as(get("/api/v1/companies/" + BALTYK + "/credit-limit/check").param("amount", "-1"),
                        PURCHASER, BALTYK, "PURCHASER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        // another tenant (even an admin of it) and unknown companies → 404
        mvc.perform(as(get("/api/v1/companies/" + BALTYK + "/credit-limit"), PENDING_ADMIN, PENDING_CO, "COMPANY_ADMIN"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMPANY_NOT_FOUND"));
        mvc.perform(get("/api/v1/companies/" + UUID.randomUUID() + "/credit-limit").header("Authorization",
                        TestJwts.system()))
                .andExpect(status().isNotFound());
        jdbc.update("DELETE FROM users.credit_limits WHERE company_id = ?", UUID.fromString(BALTYK));
    }
}
