package com.marianciuc.nexifly.users.kyb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;

import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.users.PlanTestCompanies;
import com.marianciuc.nexifly.users.PlanTestCompanies.Company;
import com.marianciuc.nexifly.users.TestContainers;
import com.marianciuc.nexifly.users.TestKeycloak;
import com.marianciuc.nexifly.users.TestRegistry;
import com.marianciuc.nexifly.users.domain.KybStatus;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.domain.Repositories.VerificationCaseRepository;
import com.marianciuc.nexifly.users.subscription.SubscriptionService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * WS-0 F2: a warehouse-only company (registered without BUY/SELL) that later switches MARKET on chooses its
 * capabilities when submitting the verification; without MARKET that is 402, with nothing to request 422.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class KybSubmitCapabilitiesIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    AppUserRepository users;
    @Autowired
    CompanyRepository companies;
    @Autowired
    VerificationCaseRepository cases;
    @Autowired
    SubscriptionService subscriptions;

    @Test
    void warehouseOnly_withMarket_submitWithCapabilities_isAccepted_andStoresThem() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.START, Set.of(PlanModule.MARKET), true);
        mvc.perform(admin(c, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/companies/me/verification")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requestedCapabilities.length()").value(0));

        submit(c, "{\"capabilities\":[\"BUY\",\"SELL\"]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.requestedCapabilities[0]").value("BUY"))
                .andExpect(jsonPath("$.requestedCapabilities[1]").value("SELL"));

        var company = companies.findById(c.id()).orElseThrow();
        assertThat(company.getRequestedCapabilities()).containsExactly("BUY", "SELL");
        assertThat(company.getStatus()).isEqualTo(KybStatus.PENDING);
        assertThat(cases.findFirstByCompanyIdOrderBySubmittedAtDesc(c.id()).orElseThrow().getRequestedCapabilities())
                .containsExactly("BUY", "SELL");
    }

    @Test
    void warehouseOnly_withoutMarket_submitWithCapabilities_is402() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);

        submit(c, "{\"capabilities\":[\"BUY\"]}").andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("MODULE_NOT_ENABLED"))
                .andExpect(jsonPath("$.module").value("MARKET"));

        var company = companies.findById(c.id()).orElseThrow();
        assertThat(company.getRequestedCapabilities()).isEmpty();
        assertThat(company.getStatus()).isEqualTo(KybStatus.NOT_VERIFIED);
    }

    @Test
    void noCapabilitiesAnywhere_is422() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.START, Set.of(PlanModule.MARKET), true);

        mvc.perform(admin(c, post("/api/v1/companies/me/verification/submit")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("KYB_CAPABILITIES_INVALID"));
        submit(c, "{}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("KYB_CAPABILITIES_INVALID"));
        assertThat(companies.findById(c.id()).orElseThrow().getStatus()).isEqualTo(KybStatus.NOT_VERIFIED);
    }

    @Test
    void invalidChoice_sellWithoutBuy_orEmptyList_is422() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.START, Set.of(PlanModule.MARKET), true);

        submit(c, "{\"capabilities\":[\"SELL\"]}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("KYB_CAPABILITIES_INVALID"));
        submit(c, "{\"capabilities\":[]}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("KYB_CAPABILITIES_INVALID"));
        submit(c, "{\"capabilities\":[\"BUY\",\"CARRY\"]}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("KYB_CAPABILITIES_INVALID"));
    }

    @Test
    void existingCompany_withStoredCapabilities_submitWithoutBody_isUnchanged() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.START, Set.of(PlanModule.MARKET), true);
        var stored = companies.findById(c.id()).orElseThrow();
        stored.setRequestedCapabilities(new java.util.LinkedHashSet<>(Set.of("BUY")));
        companies.save(stored);

        mvc.perform(admin(c, post("/api/v1/companies/me/verification/submit"))).andExpect(status().isOk());

        assertThat(companies.findById(c.id()).orElseThrow().getRequestedCapabilities()).containsExactly("BUY");
        assertThat(cases.findFirstByCompanyIdOrderBySubmittedAtDesc(c.id()).orElseThrow().getRequestedCapabilities())
                .containsExactly("BUY");
    }

    private ResultActions submit(Company c, String body) throws Exception {
        return mvc.perform(admin(c, post("/api/v1/companies/me/verification/submit"))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static MockHttpServletRequestBuilder admin(Company c, MockHttpServletRequestBuilder req) {
        return req.header("Authorization", c.adminBearer());
    }
}
