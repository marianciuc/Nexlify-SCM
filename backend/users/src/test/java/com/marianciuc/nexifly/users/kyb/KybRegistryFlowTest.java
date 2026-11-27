package com.marianciuc.nexifly.users.kyb;

import org.junit.jupiter.api.Tag;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.users.TestContainers;
import com.marianciuc.nexifly.users.TestKeycloak;
import com.marianciuc.nexifly.users.TestRegistry;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybStatus;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.domain.Repositories.VerificationCaseRepository;
import com.marianciuc.nexifly.users.domain.VerificationCase;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi.Record;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi.Result;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * BL-54 end to end inside users with integration faked at its boundary ({@link TestRegistry}): seeded cases are
 * scored from registry results, the officer recheck goes to integration, duplicate events are no-ops (T-KYB-08),
 * monitoring and periodic re-verification (T-KYB-06, T-KYB-07). Only companies created here are mutated.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class KybRegistryFlowTest {

    static final String PLATFORM = "00000000-0000-0000-0000-000000000001";
    static final String VERIFIER = "10000000-0000-0000-0000-000000000003";
    static final UUID AGROPOL_CASE = UUID.fromString("30000000-0000-0000-0000-000000000020");
    static final UUID NOWAK_CASE = UUID.fromString("30000000-0000-0000-0000-000000000040");

    @Autowired
    MockMvc mvc;
    @Autowired
    TestRegistry.FakeRegistry registry;
    @Autowired
    VerificationCaseRepository cases;
    @Autowired
    CompanyRepository companies;
    @Autowired
    KybService kyb;
    @Autowired
    KybMonitoring monitoring;
    @Autowired
    RegistryCheckCompletedListener listener;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JsonMapper json;

    @Test
    void seededCasesAreScoredFromIntegrationResults() {
        VerificationCase agro = cases.findById(AGROPOL_CASE).orElseThrow();
        assertThat(agro.getChecksStatus()).isEqualTo("COMPLETED");
        assertThat(agro.getRegistryMode()).isEqualTo("MOCK");
        assertThat(agro.getRegistryCheckId()).isNotNull();
        RegistryRecord r = kyb.registryRecord(agro).orElseThrow();
        assertThat(r.ibanWhitelisted("PL84101010230000261395123456")).isTrue();
        assertThat(r.representatives()).containsExactly("Piotr Rolny", "Anna Zielińska");
        assertThat(agro.getRegistriesJson()).contains("\"registry\":\"VAT_WHITELIST\",\"state\":\"OK\"");
        VerificationCase pomorze = cases.findById(UUID.fromString("30000000-0000-0000-0000-000000000050")).orElseThrow();
        assertThat(pomorze.getKybPoints()).isEqualTo(20);
        VerificationCase likwidator = cases.findById(UUID.fromString("30000000-0000-0000-0000-000000000060")).orElseThrow();
        assertThat(likwidator.getBlockingFlagCode()).isEqualTo("LIQUIDATION_OR_INSOLVENCY");
    }

    @Test
    void officerRecheckAsksIntegrationAgainForTheSameCase() throws Exception {
        int before = registry.requests.size();
        mvc.perform(post("/api/v1/verification/cases/" + NOWAK_CASE + "/recheck")
                        .header("Authorization", TestJwts.bearer(VERIFIER, PLATFORM, "VERIFICATION_OFFICER", "PLATFORM,CARRY")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registries[0].registry").value("VAT_WHITELIST"));
        RegistryApi.CheckRequest last = registry.requests.get(registry.requests.size() - 1);
        assertThat(registry.requests).hasSize(before + 1);
        assertThat(last.caseId()).isEqualTo(NOWAK_CASE);
        assertThat(last.rerun()).isTrue();
        assertThat(last.purpose()).isEqualTo("RECHECK");
        assertThat(cases.findById(NOWAK_CASE).orElseThrow().getChecksStatus()).isEqualTo("COMPLETED");
    }

    @Test
    void duplicateRegistryCheckCompletedIsANoOp() {
        VerificationCase agro = cases.findById(AGROPOL_CASE).orElseThrow();
        Company c = companies.findById(agro.getCompanyId()).orElseThrow();
        RegistryApi.CheckCompleted done = registry.completed(agro.getRegistryCheckId(), new RegistryApi.CheckRequest(
                agro.getId(), c.getId(), c.getNip(), c.getBankIban(), false, "RECHECK", true, false));
        String envelope = json.writeValueAsString(java.util.Map.of("eventId", UUID.randomUUID().toString(),
                "eventType", "RegistryCheckCompleted", "correlationId", UUID.randomUUID().toString(), "payload", done));
        int checkedBefore = outboxCount("CompanyVerificationChecked", agro.getCompanyId());

        assertThat(listener.handle(envelope)).isTrue();
        assertThat(listener.handle(envelope)).isFalse();

        assertThat(outboxCount("CompanyVerificationChecked", agro.getCompanyId())).isEqualTo(checkedBefore + 1);
    }

    @Test
    void monitoringFlagsAVatStatusChangeAndBlocksALiquidation() throws Exception {
        UUID vatChanged = verifiedCompany(nip("731"));
        UUID liquidated = verifiedCompany(nip("732"));
        String vatNip = companies.findById(vatChanged).orElseThrow().getNip();
        String liqNip = companies.findById(liquidated).orElseThrow().getNip();
        registry.override(vatNip, results -> replace(results, "VAT_WHITELIST", r -> new Record(r.found(), r.active(),
                r.legalName(), r.legalForm(), r.address(), r.regon(), r.krs(), r.pkd(), r.startDate(), r.endDate(),
                "Zwolniony", r.ibans(), r.ibanAssigned(), r.representatives(), r.flags(), r.vatEuValid(), r.entityType())));
        registry.override(liqNip, results -> replace(results, "KRS", r -> new Record(r.found(), r.active(), r.legalName(),
                r.legalForm(), r.address(), r.regon(), r.krs(), r.pkd(), r.startDate(), r.endDate(), r.statusVat(),
                r.ibans(), r.ibanAssigned(), r.representatives(), List.of("LIQUIDATION"), r.vatEuValid(), r.entityType())));

        int requested = monitoring.requestMonitoring();

        assertThat(requested).isGreaterThanOrEqualTo(2);
        Company changed = companies.findById(vatChanged).orElseThrow();
        assertThat(changed.getStatus()).isEqualTo(KybStatus.REVERIFICATION_DUE);
        assertThat(changed.getReverificationDueAt()).isNotNull();
        assertThat(changed.isBlocked()).isFalse();
        assertThat(jdbc.queryForObject("""
                SELECT payload->'payload'->>'reason' FROM outbox_events
                WHERE event_type = 'CompanyReverificationRequired' AND aggregate_id = ?""", String.class, vatChanged))
                .isEqualTo("REGISTRY_CHANGE");
        Company blocked = companies.findById(liquidated).orElseThrow();
        assertThat(blocked.isBlocked()).isTrue();
        assertThat(blocked.getBlockNote()).contains("LIQUIDATION");
        assertThat(outboxCount("CompanyBlocked", liquidated)).isEqualTo(1);
        // seeded verified companies did not change in the registries
        assertThat(companies.findById(UUID.fromString("00000000-0000-0000-0000-000000000020")).orElseThrow().getStatus())
                .isEqualTo(KybStatus.VERIFIED);
        assertThat(registry.requests).anyMatch(r -> "MONITORING".equals(r.purpose()) && r.refresh());
    }

    @Test
    void periodicReverificationAfterTwelveMonthsAndBlockAfterGrace() throws Exception {
        UUID due = verifiedCompany(nip("733"));
        UUID overdue = verifiedCompany(nip("734"));
        tx.executeWithoutResult(s -> {
            companies.findById(due).orElseThrow().setReverifyAt(LocalDate.now().minusDays(1));
            Company o = companies.findById(overdue).orElseThrow();
            o.setStatus(KybStatus.REVERIFICATION_DUE);
            o.setReverificationDueAt(java.time.Instant.now().minusSeconds(3600));
        });

        monitoring.periodic();

        assertThat(companies.findById(due).orElseThrow().getStatus()).isEqualTo(KybStatus.REVERIFICATION_DUE);
        assertThat(jdbc.queryForObject("""
                SELECT payload->'payload'->>'reason' FROM outbox_events
                WHERE event_type = 'CompanyReverificationRequired' AND aggregate_id = ?""", String.class, due))
                .isEqualTo("PERIODIC");
        Company o = companies.findById(overdue).orElseThrow();
        assertThat(o.isBlocked()).isTrue();
        assertThat(o.getBlockReason()).isEqualTo("REVERIFICATION_MISSED");
    }

    // ------------------------------------------------------------------------------------------ helpers

    private int outboxCount(String type, UUID aggregateId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = ? AND aggregate_id = ?",
                Integer.class, type, aggregateId);
        return n == null ? 0 : n;
    }

    /** Registers "Firma {nip} sp. z o.o." (= the synthesized registry answer) and marks it VERIFIED. */
    private UUID verifiedCompany(String nip) throws Exception {
        String body = mvc.perform(post("/api/v1/companies/register").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"Firma %s sp. z o.o.","tax_id":"%s","email":"kyb-%s@test.pl",
                         "address":{"street":"ul. Testowa 1, 00-950 Warszawa"},"admin":{"name":"Ala Test","phone":"+48 600"},
                         "capabilities":["BUY"]}""".formatted(nip, nip, nip)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(body, "$.companyId"));
        tx.executeWithoutResult(s -> {
            Company c = companies.findById(id).orElseThrow();
            c.setStatus(KybStatus.VERIFIED);
            c.setCapabilities(new java.util.LinkedHashSet<>(List.of("BUY")));
            c.setReverifyAt(LocalDate.now().plusMonths(12));
        });
        return id;
    }

    /** A NIP with a valid checksum starting with the prefix (weights 6,5,7,2,3,4,5,6,7). */
    static String nip(String prefix) {
        int[] w = {6, 5, 7, 2, 3, 4, 5, 6, 7};
        for (long n = 0; n < 1_000_000; n++) {
            String body = prefix + String.format("%0" + (9 - prefix.length()) + "d", n);
            int sum = 0;
            for (int i = 0; i < 9; i++) {
                sum += (body.charAt(i) - '0') * w[i];
            }
            int check = sum % 11;
            String full = body + check;
            if (check < 10 && !full.endsWith("13") && !full.endsWith("77") && !full.endsWith("99")
                    && !full.endsWith("66") && !full.endsWith("68") && !full.endsWith("55")) {
                return full;
            }
        }
        throw new IllegalStateException();
    }

    private static List<Result> replace(List<Result> results, String registry, java.util.function.UnaryOperator<Record> change) {
        List<Result> out = new ArrayList<>();
        for (Result r : results) {
            out.add(registry.equals(r.registry())
                    ? new Result(r.registry(), r.status(), r.mode(), r.fetchedAt(), r.cached(), change.apply(r.record()), r.error())
                    : r);
        }
        return out;
    }
}
