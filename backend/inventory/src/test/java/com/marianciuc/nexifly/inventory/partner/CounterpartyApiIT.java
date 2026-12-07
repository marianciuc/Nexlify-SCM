package com.marianciuc.nexifly.inventory.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.partner.CounterpartyService.Kind;

/** The counterparty directory over HTTP on the real schema. */
class CounterpartyApiIT extends IntegrationTestBase {

    static final String URL = "/api/v1/inventory/counterparties";

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    CounterpartyService service;

    UUID company;

    @BeforeEach
    void freshCompany() {
        company = UUID.randomUUID();
    }

    MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder b) {
        return as(b, company, "COMPANY_ADMIN", "");
    }

    MockHttpServletRequestBuilder of(UUID other, MockHttpServletRequestBuilder b) {
        return as(b, other, "COMPANY_ADMIN", "");
    }

    static String nip() {
        while (true) {
            String nine = Integer.toString(ThreadLocalRandom.current().nextInt(100_000_000, 1_000_000_000));
            String nip = NipTest.withCheckDigit(nine);
            if (nip != null) {
                return nip;
            }
        }
    }

    static String body(String name, String nip, boolean customer, boolean supplier) {
        return "{\"name\":\"%s\",\"nip\":%s,\"isCustomer\":%s,\"isSupplier\":%s}".formatted(name,
                nip == null ? "null" : "\"" + nip + "\"", customer, supplier);
    }

    String create(String json) throws Exception {
        String res = mvc.perform(admin(post(URL)).content(json)).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString();
        return com.marianciuc.nexifly.inventory.common.JsonText.mapper().readTree(res).get("id").asString();
    }

    ResultActions call(MockHttpServletRequestBuilder b) throws Exception {
        return mvc.perform(b);
    }

    @Test
    void createCustomerWithoutNipIsAllowed() throws Exception {
        call(admin(post(URL)).content("{\"name\":\" Bez NIP \",\"isCustomer\":true,\"country\":\"pl\",\"discountPct\":5}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Bez NIP"))
                .andExpect(jsonPath("$.nip").doesNotExist())
                .andExpect(jsonPath("$.isCustomer").value(true))
                .andExpect(jsonPath("$.isSupplier").value(false))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.country").value("PL"))
                .andExpect(jsonPath("$.paymentTermDays").value(14))
                .andExpect(jsonPath("$.discountPct").value(5.0));
    }

    @Test
    void duplicateNipInSameCompanyIs409ButOtherCompanyMayRepeat() throws Exception {
        String nip = nip();
        create(body("Pierwszy", nip, true, false));
        call(admin(post(URL)).content(body("Drugi", "PL " + nip, true, false)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("COUNTERPARTY_NIP_EXISTS"));
        call(of(UUID.randomUUID(), post(URL)).content(body("Obcy", nip, true, false)))
                .andExpect(status().isCreated());
        // an update that keeps the own NIP is fine, taking another counterparty's NIP is not
        String other = create(body("Trzeci", nip(), false, true));
        call(admin(put(URL + "/" + other)).content(body("Trzeci", nip, false, true)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("COUNTERPARTY_NIP_EXISTS"));
        call(admin(put(URL + "/" + other)).content(body("Trzeci zmieniony", null, false, true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Trzeci zmieniony"));
    }

    @Test
    void invalidNipIs422() throws Exception {
        call(admin(post(URL)).content(body("Zły NIP", "1234567890", true, false)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_NIP_INVALID"));
    }

    @Test
    void neitherCustomerNorSupplierIs422() throws Exception {
        call(admin(post(URL)).content(body("Nikt", null, false, false)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_KIND_REQUIRED"));
        call(admin(post(URL)).content("{\"name\":\"Brak flag\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_KIND_REQUIRED"));
    }

    @Test
    void invalidFieldsAre400() throws Exception {
        call(admin(post(URL)).content("{\"name\":\" \",\"isCustomer\":true}")).andExpect(status().isBadRequest());
        for (String bad : new String[]{"\"discountPct\":100.5", "\"paymentTermDays\":-1",
                "\"paymentTermDays\":366", "\"country\":\"POL\"", "\"country\":\"P1\"", "\"country\":\"P\""}) {
            call(admin(post(URL)).content("{\"name\":\"X\",\"isCustomer\":true," + bad + "}"))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("COUNTERPARTY_INVALID"));
        }
        call(admin(post(URL)).content("{\"name\":\"X\",\"isCustomer\":true,\"paymentTermDays\":365}"))
                .andExpect(status().isCreated());
        call(admin(post(URL)).content("{\"name\":\"" + "x".repeat(256) + "\",\"isCustomer\":true}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void foreignCounterpartyIs404OnGetPutArchive() throws Exception {
        String id = create(body("Mój", null, true, false));
        UUID stranger = UUID.randomUUID();
        call(of(stranger, get(URL + "/" + id))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_NOT_FOUND"));
        call(of(stranger, put(URL + "/" + id)).content(body("Mój", null, true, false)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("COUNTERPARTY_NOT_FOUND"));
        call(of(stranger, post(URL + "/" + id + "/archive"))).andExpect(status().isNotFound());
        call(of(stranger, post(URL + "/" + id + "/restore"))).andExpect(status().isNotFound());
        call(admin(get(URL + "/not-a-uuid"))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_NOT_FOUND"));
        call(admin(get(URL + "/" + id))).andExpect(status().isOk());
    }

    @Test
    void archivedIsHiddenFromDefaultListButFoundWithStatusFilter() throws Exception {
        String keep = create(body("Aktywny", null, true, false));
        String gone = create(body("Zarchiwizowany", null, true, false));
        call(admin(post(URL + "/" + gone + "/archive"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED"));
        call(admin(post(URL + "/" + gone + "/archive"))).andExpect(status().isOk()); // idempotent
        call(admin(get(URL))).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(keep));
        call(admin(get(URL + "?status=ARCHIVED"))).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(gone));
        call(admin(get(URL + "?status=all"))).andExpect(jsonPath("$.totalElements").value(2));
        call(admin(get(URL + "?status=nope"))).andExpect(status().isBadRequest());
        call(admin(post(URL + "/" + gone + "/restore"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        call(admin(get(URL))).andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void listIsPagedAndFiltersByKind() throws Exception {
        String nip = nip();
        for (int i = 1; i <= 5; i++) {
            create(body("Klient " + i, i == 1 ? nip : null, true, false));
        }
        create(body("Dostawca A", null, false, true));
        create(body("Obie strony", null, true, true));
        call(admin(get(URL + "?size=3&page=0"))).andExpect(jsonPath("$.content.length()").value(3))
                .andExpect(jsonPath("$.totalElements").value(7)).andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.content[0].name").value("Dostawca A"));
        call(admin(get(URL + "?size=3&page=2"))).andExpect(jsonPath("$.content.length()").value(1));
        call(admin(get(URL + "?kind=SUPPLIER"))).andExpect(jsonPath("$.totalElements").value(2));
        call(admin(get(URL + "?kind=customer"))).andExpect(jsonPath("$.totalElements").value(6));
        call(admin(get(URL + "?kind=OTHER"))).andExpect(status().isBadRequest());
        call(admin(get(URL + "?q=dostawca"))).andExpect(jsonPath("$.totalElements").value(1));
        call(admin(get(URL + "?q=" + nip.substring(2, 8)))).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].nip").value(nip));
        call(admin(get(URL + "?q=100%25"))).andExpect(jsonPath("$.totalElements").value(0));
        call(of(UUID.randomUUID(), get(URL))).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void platformCompanyIsFilledWhenNipMatchesSellerProfiles() throws Exception {
        String nip = nip();
        UUID platform = UUID.randomUUID();
        jdbc.update("INSERT INTO seller_profiles (company_id, name, city, nip) VALUES (?, 'Publiczna Nazwa S.A.', 'Łódź', ?)",
                platform, nip.substring(0, 3) + "-" + nip.substring(3));
        String id = create(body("Moja nazwa", nip, true, false));
        call(admin(get(URL + "/" + id))).andExpect(jsonPath("$.platformCompanyName").value("Publiczna Nazwa S.A."))
                .andExpect(jsonPath("$.city").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT platform_company_id FROM counterparties WHERE id = ?::uuid", UUID.class,
                id)).isEqualTo(platform);
        // the NIP of the caller's own company never points at itself
        jdbc.update("INSERT INTO seller_profiles (company_id, name, city, nip) VALUES (?, 'Ja sam', 'X', ?)", company,
                nip());
        String ownNip = jdbc.queryForObject("SELECT nip FROM seller_profiles WHERE company_id = ?", String.class, company);
        String own = create(body("Własna firma", ownNip, true, false));
        call(admin(get(URL + "/" + own))).andExpect(jsonPath("$.platformCompanyName").doesNotExist());
        // clearing the NIP clears the link
        call(admin(put(URL + "/" + id)).content(body("Moja nazwa", null, true, false)))
                .andExpect(jsonPath("$.platformCompanyName").doesNotExist());
    }

    @Test
    void operatorSeesNoDiscountPct() throws Exception {
        String id = create("{\"name\":\"Rabatowy\",\"isCustomer\":true,\"discountPct\":7.5}");
        call(admin(get(URL + "/" + id))).andExpect(jsonPath("$.discountPct").value(7.5));
        call(as(get(URL + "/" + id), company, "WAREHOUSE_OPERATOR", ""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Rabatowy"))
                .andExpect(jsonPath("$.discountPct").doesNotExist());
        call(as(get(URL), company, "WAREHOUSE_OPERATOR", ""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].discountPct").doesNotExist());
        call(as(post(URL), company, "WAREHOUSE_OPERATOR", "").content(body("Nie", null, true, false)))
                .andExpect(status().isForbidden());
        call(as(get(URL), company, "CATALOG_MODERATOR", "")).andExpect(status().isForbidden());
    }

    @Test
    void requireActiveChecksStatusAndRole() throws Exception {
        UUID customer = UUID.fromString(create(body("Tylko klient", null, true, false)));
        UUID supplier = UUID.fromString(create(body("Tylko dostawca", null, false, true)));
        assertThat(service.requireActive(company, customer, Kind.CUSTOMER).getName()).isEqualTo("Tylko klient");
        assertThat(service.requireActive(company, supplier, Kind.SUPPLIER).isSupplier()).isTrue();
        assertThatThrownBy(() -> service.requireActive(company, customer, Kind.SUPPLIER))
                .isInstanceOf(ValidationException.class).hasMessageContaining("not marked");
        assertThatThrownBy(() -> service.requireActive(UUID.randomUUID(), customer, Kind.CUSTOMER))
                .isInstanceOf(NotFoundException.class);
        call(admin(post(URL + "/" + customer + "/archive"))).andExpect(status().isOk());
        assertThatThrownBy(() -> service.requireActive(company, customer, Kind.CUSTOMER))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void nonWritersAreForbiddenAndFinanceCanRead() throws Exception {
        String id = create(body("Chroniony", null, true, false));
        for (MockHttpServletRequestBuilder b : new MockHttpServletRequestBuilder[]{
                put(URL + "/" + id).content(body("Chroniony", null, true, false)),
                post(URL + "/" + id + "/archive"), post(URL + "/" + id + "/restore")}) {
            call(as(b, company, "WAREHOUSE_OPERATOR", "")).andExpect(status().isForbidden());
        }
        call(as(get(URL + "/" + id), company, "COMPANY_FINANCE", "")).andExpect(status().isOk());
        call(as(get(URL), company, "COMPANY_FINANCE", "")).andExpect(status().isOk());
        call(as(post(URL).content(body("Nie", null, true, false)), company, "COMPANY_FINANCE", ""))
                .andExpect(status().isForbidden());
        call(as(put(URL + "/" + id).content(body("Nie", null, true, false)), company, "COMPANY_FINANCE", ""))
                .andExpect(status().isForbidden());
        call(as(post(URL + "/" + id + "/archive"), company, "COMPANY_FINANCE", ""))
                .andExpect(status().isForbidden());
    }

    @Test
    void updateKeepsArchivedStatus() throws Exception {
        String id = create(body("Stary", null, true, false));
        call(admin(post(URL + "/" + id + "/archive"))).andExpect(status().isOk());
        call(admin(put(URL + "/" + id)).content(body("Stary zmieniony", null, true, true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ARCHIVED"))
                .andExpect(jsonPath("$.name").value("Stary zmieniony"));
    }

    @Test
    void nipWithNbspAndLongGarbageInTheErrorIsHandled() throws Exception {
        String nip = nip();
        call(admin(post(URL)).content(body("Z NBSP", "PL\u00a0" + nip.substring(0, 3) + "\u00a0" + nip.substring(3),
                true, false))).andExpect(status().isCreated()).andExpect(jsonPath("$.nip").value(nip));
        String bad = call(admin(post(URL)).content(body("Zły", "9".repeat(200), true, false)))
                .andExpect(status().isUnprocessableContent()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(bad).doesNotContain("9".repeat(40));
    }

    @Test
    void duplicateNipConstraintIsRecognisedByNameOrSqlState() {
        var byName = new org.hibernate.exception.ConstraintViolationException("dup",
                new java.sql.SQLException("x", "00000"), "uq_counterparties_company_nip");
        assertThat(CounterpartyService.isNipDuplicate(new org.springframework.dao.DataIntegrityViolationException(
                "whatever", byName))).isTrue();
        assertThat(CounterpartyService.isNipDuplicate(new org.springframework.dao.DataIntegrityViolationException(
                "whatever", new java.sql.SQLException("x", "23505")))).isTrue();
        assertThat(CounterpartyService.isNipDuplicate(new org.springframework.dao.DataIntegrityViolationException(
                "uq_counterparties_company_nip in the text only", new java.sql.SQLException("x", "23503"))))
                .isFalse();
    }
}
