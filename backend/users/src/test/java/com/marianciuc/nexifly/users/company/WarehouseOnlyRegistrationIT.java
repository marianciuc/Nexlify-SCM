package com.marianciuc.nexifly.users.company;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.users.TestContainers;
import com.marianciuc.nexifly.users.TestKeycloak;
import com.marianciuc.nexifly.users.TestRegistry;
import com.marianciuc.nexifly.users.auth.CompanyCapabilities;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.subscription.SubscriptionService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * WS-0: a company registers without BUY/SELL (warehouse only, START plan, no MARKET), the founder is admin and
 * warehouse supervisor, and the MARKET module gates BUY/SELL in the effective capabilities.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class WarehouseOnlyRegistrationIT {

    static final UUID BALTYK = UUID.fromString("00000000-0000-0000-0000-000000000010");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    CompanyRepository companies;
    @Autowired
    AppUserRepository users;
    @Autowired
    SubscriptionService subscriptions;

    @Test
    void register_withoutCapabilities_createsStartSubscription_andFounderIsAdminAndSupervisor() throws Exception {
        UUID companyId = register("9876543210", "sklep@warehouse-only.pl", "[]");

        assertThat(jdbc.queryForObject("SELECT plan || '/' || modules FROM company_subscriptions WHERE company_id = ?",
                String.class, companyId)).isEqualTo("START/");
        assertThat(subscriptions.marketEnabled(companyId)).isFalse();
        AppUser founder = users.findByEmailIgnoreCase("sklep@warehouse-only.pl").orElseThrow();
        assertThat(founder.getRoles()).containsExactlyInAnyOrder("COMPANY_ADMIN", "WAREHOUSE_SUPERVISOR");
        assertThat(companies.findById(companyId).orElseThrow().getRequestedCapabilities()).isEmpty();
    }

    @Test
    void register_withBuy_enablesMarket() throws Exception {
        UUID companyId = register("5555555555", "kupiec@market-on.pl", "[\"BUY\"]");

        assertThat(jdbc.queryForObject("SELECT plan || '/' || modules FROM company_subscriptions WHERE company_id = ?",
                String.class, companyId)).isEqualTo("START/MARKET");
        assertThat(companies.findById(companyId).orElseThrow().getRequestedCapabilities()).containsExactly("BUY");
    }

    @Test
    void disablingMarket_removesBuySellFromEffective_andReenablingRestores() {
        var baltyk = companies.findById(BALTYK).orElseThrow();
        List<String> withMarket = CompanyCapabilities.effective(baltyk, subscriptions.marketEnabled(BALTYK), false);
        assertThat(withMarket).contains("BUY");
        try {
            subscriptions.change(BALTYK, Plan.MAGAZYN_PRO, Set.of(), false);
            assertThat(CompanyCapabilities.effective(baltyk, subscriptions.marketEnabled(BALTYK), false))
                    .doesNotContain("BUY", "SELL");
            subscriptions.change(BALTYK, Plan.MAGAZYN_PRO, Set.of(PlanModule.MARKET), false);
            assertThat(CompanyCapabilities.effective(baltyk, subscriptions.marketEnabled(BALTYK), false))
                    .containsExactlyElementsOf(withMarket);
        } finally {
            subscriptions.change(BALTYK, Plan.MAGAZYN_PRO, Set.of(PlanModule.MARKET), false);
        }
    }

    private UUID register(String nip, String email, String capabilities) throws Exception {
        String body = """
                {"name":"Firma %s","tax_id":"%s","email":"%s","address":{"street":"ul. Nowa 1, 00-950 Warszawa"},
                 "admin":{"name":"Ala Nowa","phone":"+48 600"},"capabilities":%s}""".formatted(nip, nip, email, capabilities);
        mvc.perform(post("/api/v1/companies/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is2xxSuccessful());
        return users.findByEmailIgnoreCase(email).orElseThrow().getCompanyId();
    }
}
